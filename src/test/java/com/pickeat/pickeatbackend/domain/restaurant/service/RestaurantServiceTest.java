package com.pickeat.pickeatbackend.domain.restaurant.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pickeat.pickeatbackend.domain.restaurant.client.GooglePlaceResponse;
import com.pickeat.pickeatbackend.domain.restaurant.dto.RestaurantNavigationLinksResponse;
import com.pickeat.pickeatbackend.domain.restaurant.dto.RestaurantResponse;
import com.pickeat.pickeatbackend.domain.restaurant.entity.DataProvider;
import com.pickeat.pickeatbackend.domain.restaurant.entity.FoodCategory;
import com.pickeat.pickeatbackend.domain.restaurant.entity.Restaurant;
import com.pickeat.pickeatbackend.domain.restaurant.repository.RestaurantRepository;
import com.pickeat.pickeatbackend.domain.review.entity.Review;
import com.pickeat.pickeatbackend.domain.review.service.ReviewSummaryService;
import com.pickeat.pickeatbackend.global.exception.BusinessException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class RestaurantServiceTest {

    @Mock
    private RestaurantRepository restaurantRepository;

    @Mock
    private ReviewSummaryService reviewSummaryService;

    @InjectMocks
    private RestaurantService restaurantService;

    @Test
    @DisplayName("존재하지 않는 식당이면 예외가 발생한다")
    void throwsWhenRestaurantNotFound() {
        when(restaurantRepository.findById(1L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> restaurantService.getRestaurant(1L, null))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("존재하지 않는 식당의 지도 링크를 조회하면 예외가 발생한다")
    void throwsWhenNavigationLinksRestaurantNotFound() {
        when(restaurantRepository.findById(1L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> restaurantService.getNavigationLinks(1L))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("지도 링크 조회에 성공한다")
    void returnsNavigationLinks() {
        Restaurant restaurant = Restaurant.builder()
                .name("테스트 식당")
                .latitude(37.58)
                .longitude(127.0)
                .build();
        when(restaurantRepository.findById(1L)).thenReturn(Optional.of(restaurant));

        RestaurantNavigationLinksResponse response = restaurantService.getNavigationLinks(1L);

        assertThat(response.kakaoMapUrl()).contains("37.58,127.0");
    }

    @Test
    @DisplayName("식당 상세 조회에 성공한다")
    void returnsRestaurantDetail() {
        Restaurant restaurant = Restaurant.builder()
                .name("테스트 식당")
                .foodCategory(FoodCategory.KOREAN)
                .latitude(37.58)
                .longitude(127.0)
                .build();
        when(restaurantRepository.findById(1L)).thenReturn(Optional.of(restaurant));

        RestaurantResponse response = restaurantService.getRestaurant(1L, null);

        assertThat(response.name()).isEqualTo("테스트 식당");
        assertThat(response.foodCategory()).isEqualTo(FoodCategory.KOREAN);
        assertThat(response.oneLineReview()).isEqualTo("후기가 없습니다.");
    }

    @Test
    @DisplayName("식당 상세에 사용자 후기 한줄평을 담는다")
    void returnsOneLineReviewInRestaurantDetail() {
        Restaurant restaurant = Restaurant.builder().name("테스트 식당").latitude(37.58).longitude(127.0).build();
        when(restaurantRepository.findById(1L)).thenReturn(Optional.of(restaurant));
        givenUserReview("양고기가 부드러워요");

        RestaurantResponse response = restaurantService.getRestaurant(1L, null);

        assertThat(response.oneLineReview()).isEqualTo("양고기가 부드러워요");
        assertThat(response.oneLineReviewId()).isEqualTo(100L);
    }

    @Test
    @DisplayName("사용자 후기가 없는 탐색 스팟 식당은 운영자 한줄평을 담는다")
    void fallsBackToCuratedIntroInRestaurantDetail() {
        Restaurant restaurant = Restaurant.builder().name("정돈").latitude(37.58).longitude(127.0).build();
        when(restaurantRepository.findById(1L)).thenReturn(Optional.of(restaurant));
        when(restaurantRepository.findCuratedOneLineIntro(1L)).thenReturn(Optional.of("바삭촉촉 정통 일식 돈까스"));

        RestaurantResponse response = restaurantService.getRestaurant(1L, null);

        assertThat(response.oneLineReview()).isEqualTo("바삭촉촉 정통 일식 돈까스");
        assertThat(response.oneLineReviewId()).isNull();
    }

    private void givenUserReview(String content) {
        Review review = org.mockito.Mockito.mock(Review.class);
        when(review.getId()).thenReturn(100L);
        when(review.getContent()).thenReturn(content);
        when(reviewSummaryService.findOneLineSource(1L, null)).thenReturn(Optional.of(review));
    }

    @Test
    @DisplayName("사용자 후기가 있으면 운영자 한줄평보다 후기를 먼저 담고 운영자 한줄평은 조회하지 않는다")
    void prefersUserReviewOverCuratedIntro() {
        Restaurant restaurant = Restaurant.builder().name("영동설렁탕").latitude(37.58).longitude(127.0).build();
        when(restaurantRepository.findById(1L)).thenReturn(Optional.of(restaurant));
        givenUserReview("국물이 진해요");

        assertThat(restaurantService.getRestaurant(1L, null).oneLineReview()).isEqualTo("국물이 진해요");
        org.mockito.Mockito.verify(restaurantRepository, org.mockito.Mockito.never()).findCuratedOneLineIntro(1L);
    }

    @Test
    @DisplayName("식당 상세는 자체 이미지를 먼저 두고 Google 사진으로 3장까지 채운다")
    void returnsUpToThreeImageUrlsInRestaurantDetail() {
        Restaurant curated = Restaurant.builder()
                .name("큐레이션 식당").googlePlaceId("place-1").latitude(37.58).longitude(127.0).build();
        ReflectionTestUtils.setField(curated, "id", 1L);
        ReflectionTestUtils.setField(curated, "representativeImageUrl", "/images/discovery/sinsa_01_main.jpg");
        Restaurant googleOnly = Restaurant.builder()
                .name("구글 식당").googlePlaceId("place-2").latitude(37.58).longitude(127.0).build();
        ReflectionTestUtils.setField(googleOnly, "id", 2L);
        Restaurant noSource = Restaurant.builder().name("출처 없는 식당").latitude(37.58).longitude(127.0).build();
        ReflectionTestUtils.setField(noSource, "id", 3L);
        when(restaurantRepository.findById(1L)).thenReturn(Optional.of(curated));
        when(restaurantRepository.findById(2L)).thenReturn(Optional.of(googleOnly));
        when(restaurantRepository.findById(3L)).thenReturn(Optional.of(noSource));

        assertThat(restaurantService.getRestaurant(1L, null).imageUrls()).containsExactly(
                "/images/discovery/sinsa_01_main.jpg",
                "/api/v1/restaurants/1/photo",
                "/api/v1/restaurants/1/photo?index=1");
        RestaurantResponse googleResponse = restaurantService.getRestaurant(2L, null);
        assertThat(googleResponse.imageUrls()).containsExactly(
                "/api/v1/restaurants/2/photo",
                "/api/v1/restaurants/2/photo?index=1",
                "/api/v1/restaurants/2/photo?index=2");
        assertThat(googleResponse.imageUrls().getFirst()).isEqualTo(googleResponse.representativeImageUrl());
        assertThat(restaurantService.getRestaurant(3L, null).imageUrls()).isEmpty();
    }

    private GooglePlaceResponse place(String primaryType, Double rating) {
        return new GooglePlaceResponse(
                "place-1",
                new GooglePlaceResponse.DisplayName("맛있는 식당", "ko"),
                "서울시 강남구",
                new GooglePlaceResponse.Location(37.5, 127.0),
                rating,
                42,
                "https://maps.google.com/place-1",
                List.of(),
                primaryType
        );
    }

    @Test
    @DisplayName("이름에 보정 키워드가 있으면 Google 유형보다 그 카테고리로 저장한다")
    void overridesFoodCategoryByNameKeyword() {
        GooglePlaceResponse place = new GooglePlaceResponse(
                "place-kalguksu",
                new GooglePlaceResponse.DisplayName("더샤브칼국수", "ko"),
                "인천 연수구 벤처로 10",
                new GooglePlaceResponse.Location(37.38, 126.63),
                4.2,
                29,
                "https://maps.google.com/place-kalguksu",
                List.of(),
                "japanese_restaurant"
        );
        when(restaurantRepository.findByGooglePlaceId("place-kalguksu")).thenReturn(Optional.empty());
        when(restaurantRepository.save(any(Restaurant.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Restaurant saved = restaurantService.upsertFromGoogle(place);

        assertThat(saved.getFoodCategory()).isEqualTo(FoodCategory.KOREAN);
        assertThat(saved.getSecondaryFoodCategory()).isNull();
    }

    @Test
    @DisplayName("치킨처럼 두 카테고리에 걸치는 식당은 보조 카테고리도 저장한다")
    void storesSecondaryFoodCategoryForDualKeyword() {
        GooglePlaceResponse place = new GooglePlaceResponse(
                "place-chicken",
                new GooglePlaceResponse.DisplayName("교촌치킨 연남점", "ko"),
                "서울 마포구",
                new GooglePlaceResponse.Location(37.56, 126.92),
                4.1,
                120,
                "https://maps.google.com/place-chicken",
                List.of(),
                "chicken_restaurant"
        );
        when(restaurantRepository.findByGooglePlaceId("place-chicken")).thenReturn(Optional.empty());
        when(restaurantRepository.save(any(Restaurant.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Restaurant saved = restaurantService.upsertFromGoogle(place);

        assertThat(saved.getFoodCategory()).isEqualTo(FoodCategory.KOREAN);
        assertThat(saved.getSecondaryFoodCategory()).isEqualTo(FoodCategory.PUB_BAR);
        assertThat(saved.servesAnyOf(java.util.Set.of(FoodCategory.PUB_BAR))).isTrue();
        assertThat(saved.servesAnyOf(java.util.Set.of(FoodCategory.JAPANESE))).isFalse();
    }

    @Test
    @DisplayName("검색어로 찾은 식당이 일반 유형뿐이면 검색어 카테고리로 저장하고, 구체 유형이 있으면 그 유형을 따른다")
    void usesSearchKeywordCategoriesOnlyWhenGoogleTypeIsGeneric() {
        when(restaurantRepository.findByGooglePlaceId("place-1")).thenReturn(Optional.empty());
        when(restaurantRepository.save(any(Restaurant.class))).thenAnswer(invocation -> invocation.getArgument(0));
        FoodCategoryNameOverride.Categories donburi =
                new FoodCategoryNameOverride.Categories(FoodCategory.KOREAN, FoodCategory.JAPANESE);

        Restaurant generic = restaurantService.upsertFromGoogle(place("restaurant", 4.5), donburi);
        Restaurant specific = restaurantService.upsertFromGoogle(place("ramen_restaurant", 4.5), donburi);

        assertThat(generic.getFoodCategory()).isEqualTo(FoodCategory.KOREAN);
        assertThat(generic.getSecondaryFoodCategory()).isEqualTo(FoodCategory.JAPANESE);
        assertThat(specific.getFoodCategory()).isEqualTo(FoodCategory.JAPANESE);
        assertThat(specific.getSecondaryFoodCategory()).isNull();
    }

    @Test
    @DisplayName("신규 coffee_shop 식당을 카페·디저트로 저장한다")
    void storesNewCoffeeShopAsCafeDessert() {
        when(restaurantRepository.findByGooglePlaceId("place-1")).thenReturn(Optional.empty());
        when(restaurantRepository.save(any(Restaurant.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Restaurant saved = restaurantService.upsertFromGoogle(place("coffee_shop", 4.5));

        verify(restaurantRepository).save(saved);
        assertThat(saved.getGooglePlaceId()).isEqualTo("place-1");
        assertThat(saved.getName()).isEqualTo("맛있는 식당");
        assertThat(saved.getFoodCategory()).isEqualTo(FoodCategory.CAFE_DESSERT);
        assertThat(saved.getExternalRating()).isEqualByComparingTo(BigDecimal.valueOf(4.5));
    }

    @Test
    @DisplayName("기존 식당이면 큐레이션 필드는 유지한 채 외부 필드만 갱신한다")
    void updatesExternalFieldsButKeepsCurationFieldsForExistingRestaurant() {
        Restaurant existing = Restaurant.builder()
                .googlePlaceId("place-1")
                .name("옛날 이름")
                .foodCategory(FoodCategory.CHINESE)
                .latitude(37.0)
                .longitude(127.0)
                .suitableForDate(true)
                .build();
        when(restaurantRepository.findByGooglePlaceId("place-1")).thenReturn(Optional.of(existing));
        when(restaurantRepository.save(any(Restaurant.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Restaurant updated = restaurantService.upsertFromGoogle(place("japanese_restaurant", 3.8));

        assertThat(updated.getName()).isEqualTo("맛있는 식당");
        assertThat(updated.getFoodCategory()).isEqualTo(FoodCategory.JAPANESE);
        assertThat(updated.getSuitableForDate()).isTrue();
    }

    @Test
    @DisplayName("유형이나 평점이 없는 부분 데이터도 기존 분류를 유지한 채 갱신된다")
    void keepsExistingFoodCategoryWhenGoogleDataIsPartial() {
        Restaurant existing = Restaurant.builder()
                .googlePlaceId("place-1")
                .name("옛날 이름")
                .foodCategory(FoodCategory.CHINESE)
                .latitude(37.0)
                .longitude(127.0)
                .externalRating(BigDecimal.valueOf(4.5))
                .build();
        when(restaurantRepository.findByGooglePlaceId("place-1")).thenReturn(Optional.of(existing));
        when(restaurantRepository.save(any(Restaurant.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Restaurant updated = restaurantService.upsertFromGoogle(place(null, null));

        assertThat(updated.getFoodCategory()).isEqualTo(FoodCategory.CHINESE);
        assertThat(updated.getExternalRating()).isNull();
    }

    @Test
    @DisplayName("Google 가격과 동행 신호를 저장하되 이미 큐레이션한 적합도는 유지한다")
    void storesGooglePriceAndFillsOnlyUnknownSuitability() {
        Restaurant existing = Restaurant.builder()
                .googlePlaceId("place-1")
                .name("옛날 이름")
                .foodCategory(FoodCategory.KOREAN)
                .latitude(37.0)
                .longitude(127.0)
                .suitableForFamily(false)
                .build();
        when(restaurantRepository.findByGooglePlaceId("place-1")).thenReturn(Optional.of(existing));
        when(restaurantRepository.save(any(Restaurant.class))).thenAnswer(invocation -> invocation.getArgument(0));
        GooglePlaceResponse place = new GooglePlaceResponse(
                "place-1",
                new GooglePlaceResponse.DisplayName("맛있는 식당", "ko"),
                "서울시 강남구",
                new GooglePlaceResponse.Location(37.5, 127.0),
                4.5,
                42,
                "https://maps.google.com/place-1",
                List.of(),
                "korean_restaurant",
                List.of("korean_restaurant", "restaurant"),
                new GooglePlaceResponse.PriceRange(
                        new GooglePlaceResponse.Money("KRW", "10000", 0),
                        new GooglePlaceResponse.Money("KRW", "25000", 0)),
                true,
                true,
                false,
                true
        );

        Restaurant updated = restaurantService.upsertFromGoogle(place);

        assertThat(updated.getPriceRangeStart()).isEqualByComparingTo("10000");
        assertThat(updated.getPriceRangeEnd()).isEqualByComparingTo("25000");
        assertThat(updated.getPriceCurrencyCode()).isEqualTo("KRW");
        assertThat(updated.getSuitableForFamily()).isFalse();
        assertThat(updated.getSuitableForChildren()).isTrue();
        assertThat(updated.getSuitableForGroup()).isTrue();
        assertThat(updated.getSuitableForDogs()).isTrue();
    }

    @Test
    @DisplayName("Google 전화번호와 요일별 영업시간을 저장하되 CURATED 식당은 덮어쓰지 않는다")
    void storesGooglePhoneAndOpeningHoursTextExceptCurated() {
        when(restaurantRepository.save(any(Restaurant.class))).thenAnswer(invocation -> invocation.getArgument(0));
        GooglePlaceResponse place = new GooglePlaceResponse(
                "place-1",
                new GooglePlaceResponse.DisplayName("맛있는 식당", "ko"),
                "서울시 강남구",
                new GooglePlaceResponse.Location(37.5, 127.0),
                4.5, 42, "https://maps.google.com/place-1", List.of(), "korean_restaurant",
                List.of(), null, null, null, null, null,
                new GooglePlaceResponse.OpeningHours(List.of(), List.of("월요일: 오전 11:00~오후 9:00", "화요일: 휴무일")),
                "02-123-4567");

        when(restaurantRepository.findByGooglePlaceId("place-1")).thenReturn(Optional.empty());
        Restaurant created = restaurantService.upsertFromGoogle(place);
        assertThat(created.getPhoneNumber()).isEqualTo("02-123-4567");
        assertThat(created.getOpeningHoursText()).isEqualTo("월요일: 오전 11:00~오후 9:00\n화요일: 휴무일");

        Restaurant curated = Restaurant.builder()
                .dataProvider(DataProvider.CURATED)
                .googlePlaceId("place-1")
                .name("맛있는 식당")
                .latitude(37.5)
                .longitude(127.0)
                .build();
        ReflectionTestUtils.setField(curated, "phoneNumber", "02-000-0000");
        ReflectionTestUtils.setField(curated, "openingHoursText", "매일 17:00~22:00");
        when(restaurantRepository.findByGooglePlaceId("place-1")).thenReturn(Optional.of(curated));
        Restaurant updated = restaurantService.upsertFromGoogle(place);
        assertThat(updated.getPhoneNumber()).isEqualTo("02-000-0000");
        assertThat(updated.getOpeningHoursText()).isEqualTo("매일 17:00~22:00");
    }

    private GooglePlaceResponse placeWithParking(GooglePlaceResponse.ParkingOptions parkingOptions) {
        return new GooglePlaceResponse(
                "place-1",
                new GooglePlaceResponse.DisplayName("맛있는 식당", "ko"),
                "서울시 강남구",
                new GooglePlaceResponse.Location(37.5, 127.0),
                4.5, 42, "https://maps.google.com/place-1", List.of(), "korean_restaurant",
                List.of(), null, null, null, null, null, null, null, parkingOptions);
    }

    @Test
    @DisplayName("Google parkingOptions로 주차 가능 여부를 저장하고, 값이 없으면 기존 값을 지우지 않는다")
    void storesParkingAvailableAndKeepsExistingWhenGoogleOmitsIt() {
        when(restaurantRepository.save(any(Restaurant.class))).thenAnswer(invocation -> invocation.getArgument(0));
        Restaurant existing = Restaurant.builder()
                .googlePlaceId("place-1").name("맛있는 식당").latitude(37.5).longitude(127.0).build();
        when(restaurantRepository.findByGooglePlaceId("place-1")).thenReturn(Optional.of(existing));

        restaurantService.upsertFromGoogle(placeWithParking(
                new GooglePlaceResponse.ParkingOptions(false, null, null, null, true, null, null)));
        assertThat(existing.getParkingAvailable()).isTrue();

        restaurantService.upsertFromGoogle(placeWithParking(null));
        assertThat(existing.getParkingAvailable()).isTrue();

        restaurantService.upsertFromGoogle(placeWithParking(
                new GooglePlaceResponse.ParkingOptions(null, null, null, null, null, null, null)));
        assertThat(existing.getParkingAvailable()).isTrue();

        restaurantService.upsertFromGoogle(placeWithParking(
                new GooglePlaceResponse.ParkingOptions(false, false, null, null, null, null, null)));
        assertThat(existing.getParkingAvailable()).isFalse();
    }

    @Test
    @DisplayName("CURATED 식당은 운영자가 넣은 값을 유지하고 시드에 없는 가격대·구조화 영업시간만 Google로 채운다")
    void keepsCuratedValuesAndFillsOnlyMissingOnesFromGoogle() {
        when(restaurantRepository.save(any(Restaurant.class))).thenAnswer(invocation -> invocation.getArgument(0));
        Restaurant curated = Restaurant.builder()
                .dataProvider(DataProvider.CURATED)
                .googlePlaceId("place-1").name("운영자 식당명").foodCategory(FoodCategory.WESTERN)
                .address("운영자 주소").latitude(37.1).longitude(127.1)
                .externalRating(new BigDecimal("4.3")).externalRatingCount(88)
                .build();
        when(restaurantRepository.findByGooglePlaceId("place-1")).thenReturn(Optional.of(curated));

        // 이름에 치킨이 있어 GOOGLE 식당이라면 한식·주점으로 바뀐다.
        restaurantService.upsertFromGoogle(new GooglePlaceResponse(
                "place-1", new GooglePlaceResponse.DisplayName("구글 치킨", "ko"), "구글 주소",
                new GooglePlaceResponse.Location(37.5, 127.0), 2.0, 999, "uri", List.of(), "korean_restaurant",
                List.of(), new GooglePlaceResponse.PriceRange(
                        new GooglePlaceResponse.Money("KRW", "10000", null),
                        new GooglePlaceResponse.Money("KRW", "20000", null)),
                null, null, null, null,
                new GooglePlaceResponse.OpeningHours(List.of(new GooglePlaceResponse.Period(
                        new GooglePlaceResponse.Point(1, 11, 0), new GooglePlaceResponse.Point(1, 21, 0))), List.of()),
                null));

        assertThat(curated.getName()).isEqualTo("운영자 식당명");
        assertThat(curated.getFoodCategory()).isEqualTo(FoodCategory.WESTERN);
        assertThat(curated.getSecondaryFoodCategory()).isNull();
        assertThat(curated.getAddress()).isEqualTo("운영자 주소");
        assertThat(curated.getLatitude()).isEqualTo(37.1);
        assertThat(curated.getLongitude()).isEqualTo(127.1);
        assertThat(curated.getExternalRating()).isEqualByComparingTo("4.3");
        assertThat(curated.getExternalRatingCount()).isEqualTo(88);
        assertThat(curated.getPriceRangeStart()).isEqualByComparingTo("10000");
        assertThat(curated.getOpeningWeekMinutes()).isNotEmpty();
    }

    @Test
    @DisplayName("CURATED 식당의 주차 가능 여부는 Google 값으로 덮어쓰지 않는다")
    void doesNotOverwriteCuratedParkingAvailable() {
        when(restaurantRepository.save(any(Restaurant.class))).thenAnswer(invocation -> invocation.getArgument(0));
        Restaurant curated = Restaurant.builder()
                .dataProvider(DataProvider.CURATED)
                .googlePlaceId("place-1").name("맛있는 식당").latitude(37.5).longitude(127.0)
                .parkingAvailable(false)
                .build();
        when(restaurantRepository.findByGooglePlaceId("place-1")).thenReturn(Optional.of(curated));

        restaurantService.upsertFromGoogle(placeWithParking(
                new GooglePlaceResponse.ParkingOptions(true, null, null, null, null, null, null)));

        assertThat(curated.getParkingAvailable()).isFalse();
    }

    @Test
    @DisplayName("식당 상세에 주차 가능 여부를 담는다")
    void returnsParkingAvailableInRestaurantDetail() {
        Restaurant restaurant = Restaurant.builder()
                .name("테스트 식당").latitude(37.58).longitude(127.0).parkingAvailable(true).build();
        when(restaurantRepository.findById(1L)).thenReturn(Optional.of(restaurant));

        assertThat(restaurantService.getRestaurant(1L, null).parkingAvailable()).isTrue();
    }
}
