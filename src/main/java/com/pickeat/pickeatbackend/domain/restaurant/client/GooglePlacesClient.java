package com.pickeat.pickeatbackend.domain.restaurant.client;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class GooglePlacesClient {

    // Nearby와 Text Search는 이미 Enterprise + Atmosphere SKU라 businessStatus를 추가해도 등급이 같다.
    static final String FIELD_MASK = "places.id,places.displayName,places.formattedAddress,"
        + "places.location,places.rating,places.userRatingCount,places.googleMapsUri,places.attributions,"
        + "places.primaryType,places.types,places.priceRange,places.goodForChildren,places.goodForGroups,"
        + "places.menuForChildren,places.allowsDogs,places.regularOpeningHours,places.nationalPhoneNumber,"
        + "places.parkingOptions,places.businessStatus";

    static final String PHOTO_FIELD_MASK = "photos";

    // Place Details Enterprise SKU. 다른 필드를 더하면 등급이 올라갈 수 있으니 이 두 개만 요청한다.
    static final String CONTACT_FIELD_MASK = "nationalPhoneNumber,regularOpeningHours";

    // Place Details Pro는 1,000건당 $17, 월 5,000건 무료다. Enterprise($20, 월 1,000건 무료)로 올라가지 않도록 다른 필드를 추가하지 않는다.
    static final String STATUS_FIELD_MASK = "businessStatus";

    // 관리자 운영 상태 화면이 호출 수 × 단가로 비용을 환산한다(AdminSystemService). 과금 단위(SKU)마다 하나씩 센다.
    public static final String CALLS_METRIC = "google.places.calls";
    public static final String NEARBY_SEARCH = "nearby_search";
    public static final String TEXT_SEARCH = "text_search";
    public static final String PHOTO_DETAILS = "photo_details";
    public static final String PHOTO_MEDIA = "photo_media";
    public static final String CONTACT_DETAILS = "contact_details";

    public static final String STATUS_DETAILS = "status_details";

    private final RestClient restClient;
    private final String apiKey;
    private final MeterRegistry meterRegistry;

    @Autowired
    public GooglePlacesClient(@Value("${google.places.api-key:}") String apiKey, MeterRegistry meterRegistry) {
        this(createBuilder(), apiKey, meterRegistry);
    }

    GooglePlacesClient(RestClient.Builder builder, String apiKey) {
        this(builder, apiKey, new SimpleMeterRegistry());
    }

    GooglePlacesClient(RestClient.Builder builder, String apiKey, MeterRegistry meterRegistry) {
        this.restClient = builder.baseUrl("https://places.googleapis.com").build();
        this.apiKey = apiKey;
        this.meterRegistry = meterRegistry;
    }

    // 요청을 보내기 직전에 센다. Google은 오류 응답도 과금할 수 있어 성공 여부와 상관없이 센다.
    private void count(String api) {
        meterRegistry.counter(CALLS_METRIC, "api", api).increment();
    }

    // 카테고리에 매핑된 구체적인 Google 주 유형을 넘겨 Google 서버에서 선처리시킨다.
    public List<GooglePlaceResponse> findNearbyRestaurants(
        double latitude, double longitude, double radiusMeters, RankPreference rankPreference, Set<String> includedPrimaryTypes
    ) {
        if (!Double.isFinite(latitude) || latitude < -90 || latitude > 90
            || !Double.isFinite(longitude) || longitude < -180 || longitude > 180) {
            throw new IllegalArgumentException("유효한 위도와 경도가 필요합니다.");
        }
        Objects.requireNonNull(rankPreference, "Google 후보 정렬 기준이 필요합니다.");
        if (includedPrimaryTypes == null || includedPrimaryTypes.isEmpty()) {
            throw new IllegalArgumentException("Google에 요청할 장소 유형이 최소 1개 필요합니다.");
        }
        if (includedPrimaryTypes.size() > 50) {
            throw new IllegalArgumentException("Google 장소 유형은 요청당 최대 50개까지 허용됩니다.");
        }
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("GOOGLE_PLACES_API_KEY 설정이 필요합니다.");
        }

        Map<String, Object> request = Map.of(
            "includedPrimaryTypes", List.copyOf(includedPrimaryTypes),
            "maxResultCount", 20,
            "rankPreference", rankPreference.name(),
            "languageCode", "ko",
            "locationRestriction", Map.of("circle", Map.of(
                "center", Map.of("latitude", latitude, "longitude", longitude),
                "radius", radiusMeters
            ))
        );

        count(NEARBY_SEARCH);
        NearbyResponse response = restClient.post()
            .uri("/v1/places:searchNearby")
            .header("X-Goog-Api-Key", apiKey)
            .header("X-Goog-FieldMask", FIELD_MASK)
            .contentType(MediaType.APPLICATION_JSON)
            .body(request)
            .retrieve()
            .body(NearbyResponse.class);

        // 정상 빈 JSON과 통신/응답 오류를 구분한다. 재시도나 DB 대체 조회는 하지 않는다.
        if (response == null) {
            throw new IllegalStateException("Google Places 응답 본문이 없습니다.");
        }
        return response.places() == null ? List.of() : List.copyOf(response.places());
    }

    // 검색어로 식당을 찾는다. 장소 유형이 없는 메뉴(국밥·덮밥)를 후보에 넣기 위한 것이다.
    // Text Search는 원 범위를 지원하지 않아 반경을 감싸는 사각형으로 요청한다(모서리는 반경 밖일 수 있다).
    // 영업 중·평점 3.5 이상은 Google에서 먼저 거른다. 필드 마스크가 Nearby와 같아 과금 등급도 같다.
    public List<GooglePlaceResponse> searchText(double latitude, double longitude, double radiusMeters, String query) {
        if (!Double.isFinite(latitude) || latitude < -90 || latitude > 90
            || !Double.isFinite(longitude) || longitude < -180 || longitude > 180) {
            throw new IllegalArgumentException("유효한 위도와 경도가 필요합니다.");
        }
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("검색어가 필요합니다.");
        }
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("GOOGLE_PLACES_API_KEY 설정이 필요합니다.");
        }

        double latDelta = radiusMeters / 111_000.0;
        double lngDelta = latDelta / Math.cos(Math.toRadians(latitude));
        Map<String, Object> request = Map.of(
            "textQuery", query,
            "pageSize", 20,
            "languageCode", "ko",
            "openNow", true,
            "minRating", 3.5,
            "locationRestriction", Map.of("rectangle", Map.of(
                "low", Map.of("latitude", latitude - latDelta, "longitude", longitude - lngDelta),
                "high", Map.of("latitude", latitude + latDelta, "longitude", longitude + lngDelta)
            ))
        );

        count(TEXT_SEARCH);
        NearbyResponse response = restClient.post()
            .uri("/v1/places:searchText")
            .header("X-Goog-Api-Key", apiKey)
            .header("X-Goog-FieldMask", FIELD_MASK)
            .contentType(MediaType.APPLICATION_JSON)
            .body(request)
            .retrieve()
            .body(NearbyResponse.class);
        if (response == null) {
            throw new IllegalStateException("Google Places 응답 본문이 없습니다.");
        }
        return response.places() == null ? List.of() : List.copyOf(response.places());
    }

    // 식당 사진의 임시 주소와 촬영자 표시 정보를 얻는다. Google 약관상 사진 이름(photos[].name)은 저장할 수 없고
    // 만료되므로, 매번 Place Details로 사진 이름을 새로 받은 뒤(photos 필드만 요청) Place Photo로 주소를 받는다.
    // 사진을 보여줄 때는 촬영자(authorAttributions)를 함께 표시해야 한다(Places API 정책).
    // photoIndex: Google이 돌려준 사진 순서(0부터). 그 순번의 사진이 없거나 API 키가 없으면 빈 값을 돌려준다.
    // 통신 오류는 RestClientException으로 던진다.
    public Optional<PlacePhoto> findPhoto(String placeId, int photoIndex, int maxWidthPx) {
        if (placeId == null || placeId.isBlank() || apiKey == null || apiKey.isBlank() || photoIndex < 0) {
            return Optional.empty();
        }

        count(PHOTO_DETAILS);
        PhotosResponse details = restClient.get()
            .uri(uriBuilder -> uriBuilder.path("/v1/places/" + placeId).build())
            .header("X-Goog-Api-Key", apiKey)
            .header("X-Goog-FieldMask", PHOTO_FIELD_MASK)
            .retrieve()
            .body(PhotosResponse.class);
        if (details == null || details.photos() == null || details.photos().size() <= photoIndex) {
            return Optional.empty();
        }
        PhotosResponse.Photo photo = details.photos().get(photoIndex);
        if (photo.name() == null || !photo.name().startsWith("places/")) {
            return Optional.empty();
        }

        count(PHOTO_MEDIA);
        PhotoMedia media = restClient.get()
            .uri(uriBuilder -> uriBuilder.path("/v1/" + photo.name() + "/media")
                .queryParam("maxWidthPx", maxWidthPx)
                .queryParam("skipHttpRedirect", true)
                .build())
            .header("X-Goog-Api-Key", apiKey)
            .retrieve()
            .body(PhotoMedia.class);
        if (media == null || media.photoUri() == null || media.photoUri().isBlank()) {
            return Optional.empty();
        }
        List<AuthorAttribution> authors = photo.authorAttributions() == null
            ? List.of() : List.copyOf(photo.authorAttributions());
        return Optional.of(new PlacePhoto(media.photoUri(), authors));
    }

    // 전화번호·정기 영업시간만 담긴 응답을 돌려준다. 나머지 필드는 null이다.
    public GooglePlaceResponse findContact(String placeId) {
        if (placeId == null || placeId.isBlank()) {
            throw new IllegalArgumentException("Google Place ID가 필요합니다.");
        }
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("GOOGLE_PLACES_API_KEY 설정이 필요합니다.");
        }
        count(CONTACT_DETAILS);
        GooglePlaceResponse response = restClient.get()
            .uri(uriBuilder -> uriBuilder.path("/v1/places/" + placeId).queryParam("languageCode", "ko").build())
            .header("X-Goog-Api-Key", apiKey)
            .header("X-Goog-FieldMask", CONTACT_FIELD_MASK)
            .retrieve()
            .body(GooglePlaceResponse.class);
        if (response == null) {
            throw new IllegalStateException("Google Places 응답 본문이 없습니다.");
        }
        return response;
    }

    public String findBusinessStatus(String placeId) {
        if (placeId == null || placeId.isBlank()) {
            throw new IllegalArgumentException("Google Place ID가 필요합니다.");
        }
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("GOOGLE_PLACES_API_KEY 설정이 필요합니다.");
        }
        count(STATUS_DETAILS);
        GooglePlaceResponse response = restClient.get()
            .uri("/v1/places/{placeId}", placeId)
            .header("X-Goog-Api-Key", apiKey)
            .header("X-Goog-FieldMask", STATUS_FIELD_MASK)
            .retrieve()
            .body(GooglePlaceResponse.class);
        if (response == null) {
            throw new IllegalStateException("Google Places 응답 본문이 없습니다.");
        }
        return response.businessStatus();
    }

    private static RestClient.Builder createBuilder() {
        HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(5));
        return RestClient.builder().requestFactory(requestFactory);
    }

    public enum RankPreference {
        POPULARITY, DISTANCE
    }

    record NearbyResponse(List<GooglePlaceResponse> places) {
    }

    record PhotosResponse(List<Photo> photos) {
        record Photo(String name, List<AuthorAttribution> authorAttributions) {
        }
    }

    // 사진 촬영자. displayName과 프로필 링크(uri)를 사진과 함께 보여줘야 한다.
    public record AuthorAttribution(String displayName, String uri) {
    }

    public record PlacePhoto(String uri, List<AuthorAttribution> authors) {
    }

    record PhotoMedia(String name, String photoUri) {
    }
}
