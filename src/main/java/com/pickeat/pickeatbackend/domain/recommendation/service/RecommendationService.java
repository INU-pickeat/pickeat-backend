package com.pickeat.pickeatbackend.domain.recommendation.service;

import com.pickeat.pickeatbackend.domain.member.repository.MemberRepository;
import com.pickeat.pickeatbackend.domain.recommendation.dto.RecommendationExclusionRequest;
import com.pickeat.pickeatbackend.domain.recommendation.dto.RecommendationRequest;
import com.pickeat.pickeatbackend.domain.recommendation.dto.RecommendationResponse;
import com.pickeat.pickeatbackend.domain.recommendation.entity.CompanionType;
import com.pickeat.pickeatbackend.domain.recommendation.entity.RecommendationCandidate;
import com.pickeat.pickeatbackend.domain.recommendation.entity.RecommendationExclusion;
import com.pickeat.pickeatbackend.domain.recommendation.entity.RecommendationSession;
import com.pickeat.pickeatbackend.domain.recommendation.exception.RecommendationErrorCode;
import com.pickeat.pickeatbackend.domain.recommendation.repository.RecommendationCandidateRepository;
import com.pickeat.pickeatbackend.domain.recommendation.repository.RecommendationExclusionRepository;
import com.pickeat.pickeatbackend.domain.recommendation.repository.RecommendationSessionRepository;
import com.pickeat.pickeatbackend.domain.restaurant.client.GooglePlaceResponse;
import com.pickeat.pickeatbackend.domain.restaurant.client.GooglePlacesClient;
import com.pickeat.pickeatbackend.domain.restaurant.entity.FoodCategory;
import com.pickeat.pickeatbackend.domain.restaurant.entity.Restaurant;
import com.pickeat.pickeatbackend.domain.restaurant.repository.RestaurantCandidate;
import com.pickeat.pickeatbackend.domain.restaurant.repository.RestaurantRepository;
import com.pickeat.pickeatbackend.domain.restaurant.service.FoodCategoryNameOverride.Categories;
import com.pickeat.pickeatbackend.domain.restaurant.service.FranchiseBrands;
import com.pickeat.pickeatbackend.domain.restaurant.service.OpeningHours;
import com.pickeat.pickeatbackend.domain.restaurant.service.RestaurantService;
import com.pickeat.pickeatbackend.domain.review.service.ReviewSummaryService;
import com.pickeat.pickeatbackend.global.exception.BusinessException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClientException;

// DB 우선, 부족할 때만 Google 하이브리드(M2 계약 개편). DB에서 카테고리·가격·데이트 프랜차이즈
// 필터를 통과한 유효 후보가 합계 10개 미만이거나, 요청한 카테고리 중 5개 미만인 카테고리가 있으면
// 부족한 카테고리만 Google Places로 보충한다.
@Slf4j
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class RecommendationService {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final Duration ARRIVAL_MARGIN = Duration.ofMinutes(30);
    private static final int TOP_RESULT_COUNT = 5;
    private static final int STORED_CANDIDATE_COUNT = 10;
    private static final int SAMPLING_POOL_SIZE = 15;
    private static final double SAMPLING_TEMPERATURE = 0.05;
    private static final int MIN_DB_CANDIDATES_BEFORE_GOOGLE = 10;
    private static final int MIN_DB_CANDIDATES_PER_CATEGORY = 5;
    private static final Duration GOOGLE_FILL_COOLDOWN = Duration.ofHours(6);

    // 장소 유형만으로 찾으면 한 유형으로 쏠리고(홍대 혼밥 라멘 13/20, 2026-11-09) 국밥·덮밥처럼 유형이 없는
    // 메뉴는 안 나온다. 보충할 때 이 검색어 중 1~2개를 랜덤으로 골라 Text Search를 더한다(2026-11-09 결정).
    // 검색어마다 카테고리를 둔다. 보충할 카테고리와 겹치는 검색어만 검색하고(카페만 고른 혼밥은 검색하지 않음),
    // Google이 일반 유형(restaurant)만 준 식당은 이 카테고리로 저장한다. 덮밥은 한식·일식 둘 다(2026-12-01).
    // 다른 동행 목록은 아직 정하지 않았다.
    static final Map<CompanionType, List<SearchKeyword>> SEARCH_KEYWORDS = Map.of(
            CompanionType.SOLO, List.of(
                    new SearchKeyword("국밥", new Categories(FoodCategory.KOREAN, null)),
                    new SearchKeyword("덮밥", new Categories(FoodCategory.KOREAN, FoodCategory.JAPANESE))));

    record SearchKeyword(String text, Categories categories) {
        boolean matchesAny(Set<FoodCategory> foodCategories) {
            return foodCategories.contains(categories.primary())
                    || (categories.secondary() != null && foodCategories.contains(categories.secondary()));
        }
    }

    // Google 보충 결과. 검색어로 찾은 식당은 그 검색어의 카테고리를 함께 넘긴다(장소 유형 검색이면 null).
    private record FoundPlace(GooglePlaceResponse place, Categories searchCategories) {
    }

    // failure: 검색 도중 난 Google 통신 오류. 없으면 null이고, 있으면 places에는 그 전까지 받은 식당만 있다.
    private record GoogleSearchResult(List<FoundPlace> places, RestClientException failure) {
    }

    // 같은 구역·카테고리를 최근에 Google로 보충했는지 기억한다. 식당이 원래 적은 구역에서 요청마다
    // Google을 다시 부르지 않기 위한 것이다. 키는 "카테고리:위도*100:경도*100"(약 1km 격자).
    // ponytail: 인스턴스 메모리라 재시작하면 비워지고 인스턴스가 여러 대면 공유되지 않는다. 키를 지우지 않아
    // 격자 수만큼 늘어난다. 서버를 늘리거나 지역이 넓어지면 DB 테이블이나 TTL 캐시로 옮긴다.
    private final Map<String, Instant> lastGoogleFillAt = new ConcurrentHashMap<>();

    private final GooglePlacesClient googlePlacesClient;
    private final RestaurantService restaurantService;
    private final RestaurantRepository restaurantRepository;
    private final RecommendationScoreCalculator scoreCalculator;
    private final RecommendationSessionRepository sessionRepository;
    private final RecommendationCandidateRepository candidateRepository;
    private final RecommendationExclusionRepository exclusionRepository;
    private final MemberRepository memberRepository;
    private final ReviewSummaryService reviewSummaryService;
    private final TransactionTemplate transactionTemplate;
    private final RandomGenerator random;

    @Autowired
    public RecommendationService(
            GooglePlacesClient googlePlacesClient,
            RestaurantService restaurantService,
            RestaurantRepository restaurantRepository,
            RecommendationScoreCalculator scoreCalculator,
            RecommendationSessionRepository sessionRepository,
            RecommendationCandidateRepository candidateRepository,
            RecommendationExclusionRepository exclusionRepository,
            MemberRepository memberRepository,
            ReviewSummaryService reviewSummaryService,
            TransactionTemplate transactionTemplate
    ) {
        this(googlePlacesClient, restaurantService, restaurantRepository, scoreCalculator, sessionRepository,
                candidateRepository, exclusionRepository, memberRepository, reviewSummaryService, transactionTemplate,
                new Random());
    }

    // Google 응답을 기다리는 동안 DB 커넥션을 잡지 않도록 이 메서드에는 트랜잭션을 걸지 않는다.
    // 식당 저장은 한 곳씩(upsertFromGoogle), 세션과 후보 저장은 마지막에 한 번 짧게 커밋한다.
    public RecommendationResponse recommend(RecommendationRequest request, Long memberId) {
        int radiusMeters = SearchRadius.resolve(request.latitude(), request.longitude(), request.radiusMeters());
        List<RestaurantCandidate> candidates = findValidCandidates(request, radiusMeters);

        Set<FoodCategory> categoriesToFill = categoriesToFill(request, candidates, radiusMeters);
        if (!categoriesToFill.isEmpty()) {
            Set<String> includedTypes = FoodCategory.toGooglePrimaryTypes(categoriesToFill);
            GoogleSearchResult searchResult =
                    findGooglePlaces(request, radiusMeters, includedTypes, categoriesToFill, ThreadLocalRandom.current());
            List<FoundPlace> foundPlaces = searchResult.places();
            Set<String> closedPlaceIds = foundPlaces.stream()
                    .map(FoundPlace::place)
                    .filter(place -> closurePriority(place) > 0)
                    .map(GooglePlaceResponse::id)
                    .collect(Collectors.toSet());
            foundPlaces.forEach(this::saveFoundPlace);
            // 검색이 중간에 실패했으면 기록하지 않아 다음 요청에서 다시 보충한다.
            if (searchResult.failure() == null) {
                Instant now = Instant.now();
                categoriesToFill.forEach(
                        category -> lastGoogleFillAt.put(fillKey(request, category, radiusMeters), now));
            }
            candidates = findValidCandidates(request, radiusMeters).stream()
                    .filter(candidate -> !closedPlaceIds.contains(candidate.restaurant().getGooglePlaceId()))
                    .toList();
            // 보여줄 후보가 없으면 "조건에 맞는 식당 없음"으로 오해하지 않도록 오류로 응답한다.
            if (candidates.isEmpty() && searchResult.failure() != null) {
                throw searchResult.failure();
            }
        }

        Comparator<ScoredCandidate> byPriority = candidatePriority(request.requiresParking());
        Comparator<Map.Entry<ScoredCandidate, Double>> samplingOrder =
                Comparator.comparing(Map.Entry<ScoredCandidate, Double>::getKey, byPriority)
                        .thenComparing(Map.Entry.comparingByValue(Comparator.reverseOrder()));
        List<ScoredCandidate> topCandidates = candidates.stream()
                .map(candidate -> score(candidate, request.companionType(), radiusMeters))
                .sorted(candidateOrder(byPriority))
                .limit(SAMPLING_POOL_SIZE)
                .map(candidate -> Map.entry(candidate, samplingKey(candidate)))
                .sorted(samplingOrder)
                .limit(STORED_CANDIDATE_COUNT)
                .map(Map.Entry::getKey)
                .toList();

        return transactionTemplate.execute(status -> saveSession(request, memberId, radiusMeters, topCandidates));
    }

    private RecommendationResponse saveSession(
            RecommendationRequest request, Long memberId, int radiusMeters, List<ScoredCandidate> topCandidates) {
        RecommendationRequest.PriceRange priceRange = request.priceRange();
        RecommendationSession session = sessionRepository.save(RecommendationSession.builder()
                .member(memberRepository.getReferenceById(memberId))
                .companionType(request.companionType())
                .latitude(request.latitude())
                .longitude(request.longitude())
                .priceRangeMin(priceRange == null ? null : priceRange.min())
                .priceRangeMax(priceRange == null ? null : priceRange.max())
                .radiusMeters(radiusMeters)
                .parkingRequired(request.requiresParking())
                .foodCategories(request.foodCategories())
                .build());

        List<RecommendationCandidate> savedCandidates = candidateRepository.saveAll(
                toCandidateEntities(session, topCandidates));

        return toResponse(session, topRanked(savedCandidates));
    }

    private void saveFoundPlace(FoundPlace found) {
        try {
            restaurantService.upsertFromGoogle(found.place(), found.searchCategories());
        } catch (DataIntegrityViolationException exception) {
            // 주로 다른 요청이 같은 식당을 방금 저장한 경우다. 저장된 행은 이어지는 후보 재조회에서 읽는다.
            log.warn("Google 식당 저장 건너뜀 placeId={}", found.place().id(), exception);
        }
    }

    // Google로 보충할 카테고리를 고른다. 합계가 10개 미만이면 요청한 카테고리 전부, 아니면 후보가
    // 5개 미만인 카테고리만. 합계만 보면 한 카테고리로 10개가 채워진 지역에서 나머지 카테고리를 영영
    // 가져오지 않는다. 최근에 보충한 구역·카테고리는 건너뛴다.
    private Set<FoodCategory> categoriesToFill(
            RecommendationRequest request, List<RestaurantCandidate> candidates, int radiusMeters) {
        // 보조 카테고리가 있는 식당은 두 카테고리 모두에 센다.
        Map<FoodCategory, Long> countByCategory = request.foodCategories().stream()
                .collect(Collectors.toMap(
                        category -> category,
                        category -> candidates.stream()
                                .filter(c -> c.restaurant().servesAnyOf(Set.of(category)))
                                .count()));
        boolean totalShort = candidates.size() < MIN_DB_CANDIDATES_BEFORE_GOOGLE;
        Instant cooldownStart = Instant.now().minus(GOOGLE_FILL_COOLDOWN);
        return request.foodCategories().stream()
                .filter(category -> totalShort
                        || countByCategory.getOrDefault(category, 0L) < MIN_DB_CANDIDATES_PER_CATEGORY)
                .filter(category -> {
                    Instant last = lastGoogleFillAt.get(fillKey(request, category, radiusMeters));
                    return last == null || last.isBefore(cooldownStart);
                })
                .collect(Collectors.toUnmodifiableSet());
    }

    // 반경도 키에 넣는다. 500m로 보충한 직후 2km로 다시 찾으면 넓어진 범위는 아직 채운 적이 없기 때문이다.
    private String fillKey(RecommendationRequest request, FoodCategory category, int radiusMeters) {
        return category + ":" + Math.round(request.latitude() * 100) + ":" + Math.round(request.longitude() * 100)
                + ":" + radiusMeters;
    }

    private Comparator<ScoredCandidate> candidateOrder(Comparator<ScoredCandidate> byPriority) {
        Comparator<ScoredCandidate> byScore =
                Comparator.comparingDouble((ScoredCandidate c) -> c.breakdown().totalScore()).reversed();
        return byPriority.thenComparing(byScore);
    }

    private Comparator<ScoredCandidate> candidatePriority(boolean parkingRequired) {
        Comparator<ScoredCandidate> byOpeningHours = Comparator.comparing((ScoredCandidate c) -> {
            int[] weekMinutes = c.restaurant().getOpeningWeekMinutes();
            return weekMinutes == null || weekMinutes.length == 0;
        });
        if (!parkingRequired) {
            return byOpeningHours;
        }
        return Comparator.comparing(
                (ScoredCandidate c) -> !Boolean.TRUE.equals(c.restaurant().getParkingAvailable()))
                .thenComparing(byOpeningHours);
    }

    // 같은 등급에서 exp(score / T)에 비례하는 가중치로 비복원 추출한 순서와 같다.
    private double samplingKey(ScoredCandidate candidate) {
        double uniform;
        do {
            uniform = random.nextDouble();
        } while (uniform == 0.0);
        double gumbel = -Math.log(-Math.log(uniform));
        return candidate.breakdown().totalScore() + SAMPLING_TEMPERATURE * gumbel;
    }

    // 반경을 고르지 않았을 때의 지역 기본값. 선택지·검증은 SearchRadius 참고.
    static double searchRadiusMeters(double latitude, double longitude) {
        return SearchRadius.defaultMeters(latitude, longitude);
    }

    // DB에서 반경 이내 후보를 조회한 뒤 카테고리·가격 조건을 통과한 후보만 남긴다.
    // 동행이 DATE면 프랜차이즈도 뺀다. 다른 동행 유형에는 적용하지 않는다.
    // 30분 뒤에 영업 중인 식당만 남긴다(마감 30분 전부터 제외, 30분 안에 열면 포함). 영업시간을 모르면 남긴다.
    // 주차 조건을 켜면 주차 불가(FALSE)로 확인된 식당만 뺀다. 모름(NULL)은 남긴다.
    private List<RestaurantCandidate> findValidCandidates(RecommendationRequest request, double radiusMeters) {
        ZonedDateTime arrival = ZonedDateTime.now(SEOUL).plus(ARRIVAL_MARGIN);
        return restaurantRepository.findWithinRadius(request.latitude(), request.longitude(), radiusMeters)
                .stream()
                .filter(candidate -> OpeningHours.isOpenAt(candidate.restaurant().getOpeningWeekMinutes(), arrival))
                .filter(candidate -> candidate.restaurant().servesAnyOf(request.foodCategories()))
                .filter(candidate -> matchesPriceRange(candidate.restaurant(), request.priceRange()))
                .filter(candidate -> request.companionType() != CompanionType.DATE
                        || !FranchiseBrands.isFranchise(candidate.restaurant().getName()))
                .filter(candidate -> !request.requiresParking()
                        || !Boolean.FALSE.equals(candidate.restaurant().getParkingAvailable()))
                .toList();
    }

    // 가격 무관이면 전부 포함, 가격 지정 시 식당에 가격 정보가 없으면 제외, 있으면 범위가
    // 일부라도 겹칠 때 포함한다. 식당 쪽 상한/하한이 없으면(NULL) 그 방향은 무제한으로 본다.
    private boolean matchesPriceRange(Restaurant restaurant, RecommendationRequest.PriceRange priceRange) {
        if (priceRange == null) {
            return true;
        }
        BigDecimal restaurantMin = restaurant.getPriceRangeStart();
        BigDecimal restaurantMax = restaurant.getPriceRangeEnd();
        if (restaurantMin == null && restaurantMax == null) {
            return false;
        }
        boolean withinRequestMax = restaurantMin == null || restaurantMin.compareTo(priceRange.max()) <= 0;
        boolean withinRequestMin = restaurantMax == null || restaurantMax.compareTo(priceRange.min()) >= 0;
        return withinRequestMax && withinRequestMin;
    }

    private List<RecommendationCandidate> topRanked(List<RecommendationCandidate> candidates) {
        return candidates.stream().filter(candidate -> candidate.getResultRank() <= TOP_RESULT_COUNT).toList();
    }

    // 통신 오류가 나면 남은 검색을 건너뛰고 그때까지 받은 식당을 돌려준다. 장애 때 호출마다 타임아웃을 기다리지 않는다.
    private GoogleSearchResult findGooglePlaces(RecommendationRequest request, double radiusMeters,
            Set<String> includedTypes, Set<FoodCategory> categoriesToFill, RandomGenerator random) {
        List<String> types = new ArrayList<>(includedTypes);
        Map<String, FoundPlace> uniquePlaces = new LinkedHashMap<>();
        RestClientException failure = null;
        try {
            for (int start = 0; start < types.size(); start += 50) {
                Set<String> batch = Set.copyOf(types.subList(start, Math.min(start + 50, types.size())));
                googlePlacesClient.findNearbyRestaurants(
                                request.latitude(), request.longitude(), radiusMeters,
                                GooglePlacesClient.RankPreference.POPULARITY, batch)
                        .forEach(place -> mergeFoundPlace(uniquePlaces, new FoundPlace(place, null)));
            }
            List<SearchKeyword> keywords = SEARCH_KEYWORDS.getOrDefault(request.companionType(), List.of()).stream()
                    .filter(keyword -> keyword.matchesAny(categoriesToFill))
                    .toList();
            for (SearchKeyword keyword : pickKeywords(keywords, random)) {
                googlePlacesClient.searchText(request.latitude(), request.longitude(), radiusMeters, keyword.text())
                        .forEach(place -> mergeFoundPlace(uniquePlaces, new FoundPlace(place, keyword.categories())));
            }
        } catch (RestClientException exception) {
            log.warn("추천 Google 검색 실패, 그때까지 받은 식당={}곳", uniquePlaces.size(), exception);
            failure = exception;
        }
        return new GoogleSearchResult(List.copyOf(uniquePlaces.values()), failure);
    }

    private void mergeFoundPlace(Map<String, FoundPlace> places, FoundPlace found) {
        places.merge(found.place().id(), found, (first, next) ->
                closurePriority(next.place()) > closurePriority(first.place()) ? next : first);
    }

    private int closurePriority(GooglePlaceResponse place) {
        return switch (place.businessStatus()) {
            case "CLOSED_PERMANENTLY" -> 2;
            case "CLOSED_TEMPORARILY" -> 1;
            case null, default -> 0;
        };
    }

    // 검색어 목록에서 1~2개를 랜덤으로 고른다. 목록이 비면 고르지 않는다.
    static <T> List<T> pickKeywords(List<T> keywords, RandomGenerator random) {
        if (keywords.isEmpty()) {
            return List.of();
        }
        List<T> shuffled = new ArrayList<>(keywords);
        Collections.shuffle(shuffled, random);
        int count = Math.min(shuffled.size(), 1 + random.nextInt(2));
        return List.copyOf(shuffled.subList(0, count));
    }

    @Transactional(readOnly = true)
    public RecommendationResponse getSession(Long sessionId, Long memberId) {
        RecommendationSession session = sessionRepository.findByIdAndMemberId(sessionId, memberId)
                .orElseThrow(() -> new BusinessException(RecommendationErrorCode.SESSION_NOT_FOUND));

        return toResponse(session, visibleCandidates(sessionId));
    }

    // 제외는 해당 세션 안에서만 유효하다(영구 차단 아님). 대체 후보는 세션 생성 시 저장해 둔
    // 상위 10개 중 6~10위에서만 채우며, 소진되면 반경을 넓히지 않고 5개보다 적게 노출한다.
    @Transactional
    public RecommendationResponse exclude(Long sessionId, Long memberId, RecommendationExclusionRequest request) {
        RecommendationSession session = sessionRepository.findByIdAndMemberId(sessionId, memberId)
                .orElseThrow(() -> new BusinessException(RecommendationErrorCode.SESSION_NOT_FOUND));

        Long restaurantId = request.restaurantId();
        if (!candidateRepository.existsBySessionIdAndRestaurantId(sessionId, restaurantId)) {
            throw new BusinessException(RecommendationErrorCode.CANDIDATE_NOT_FOUND);
        }

        if (!exclusionRepository.existsBySessionIdAndRestaurantId(sessionId, restaurantId)) {
            exclusionRepository.save(RecommendationExclusion.builder()
                    .session(session)
                    .restaurant(restaurantRepository.getReferenceById(restaurantId))
                    .reason(request.reason())
                    .build());
        }

        return toResponse(session, visibleCandidates(sessionId));
    }

    private RecommendationResponse toResponse(RecommendationSession session, List<RecommendationCandidate> candidates) {
        List<Long> restaurantIds = candidates.stream().map(candidate -> candidate.getRestaurant().getId()).toList();
        double latitude = session.getLatitude();
        double longitude = session.getLongitude();
        int radiusMeters = session.getRadiusMeters() != null
                ? session.getRadiusMeters()
                : SearchRadius.defaultMeters(latitude, longitude);
        return RecommendationResponse.of(session.getId(), radiusMeters, SearchRadius.options(latitude, longitude),
                session.isParkingRequired(), candidates,
                reviewSummaryService.getOneLineReviews(restaurantIds, session.getMember().getId()));
    }

    private List<RecommendationCandidate> visibleCandidates(Long sessionId) {
        Set<Long> excludedRestaurantIds = exclusionRepository.findBySessionId(sessionId).stream()
                .map(exclusion -> exclusion.getRestaurant().getId())
                .collect(Collectors.toSet());

        return candidateRepository.findBySessionIdOrderByResultRankAsc(sessionId).stream()
                .filter(candidate -> candidate.getRestaurant().getExcludedAt() == null)
                .filter(candidate -> !excludedRestaurantIds.contains(candidate.getRestaurant().getId()))
                .limit(TOP_RESULT_COUNT)
                .toList();
    }

    private ScoredCandidate score(RestaurantCandidate candidate, CompanionType companionType, double radiusMeters) {
        boolean companionMatch = isCompanionMatch(companionType, candidate.restaurant());
        RecommendationScoreCalculator.ScoreBreakdown breakdown = scoreCalculator.calculate(
                candidate.restaurant().getExternalRating(), candidate.restaurant().getExternalRatingCount(),
                candidate.distanceMeters(), radiusMeters, companionMatch);
        return new ScoredCandidate(candidate.restaurant(), candidate.distanceMeters(), breakdown);
    }

    private boolean isCompanionMatch(CompanionType companionType, Restaurant restaurant) {
        Boolean suitable = switch (companionType) {
            case DATE -> restaurant.getSuitableForDate();
            case FAMILY -> restaurant.getSuitableForFamily();
            case CHILDREN -> restaurant.getSuitableForChildren();
            case SOLO -> restaurant.getSuitableForSolo();
            case GROUP -> restaurant.getSuitableForGroup();
            case DOG -> restaurant.getSuitableForDogs();
        };
        // 팀이 입력한 적합도가 없으면 이름의 메뉴 키워드로 추정한다(예: 파스타 → 데이트 적합, 라멘 → 혼밥 적합).
        if (suitable == null) {
            return CompanionNameHint.find(restaurant.getName(), companionType).orElse(false);
        }
        return suitable;
    }

    private List<RecommendationCandidate> toCandidateEntities(RecommendationSession session, List<ScoredCandidate> scored) {
        return IntStream.range(0, scored.size())
                .mapToObj(i -> {
                    ScoredCandidate candidate = scored.get(i);
                    RecommendationScoreCalculator.ScoreBreakdown breakdown = candidate.breakdown();
                    return RecommendationCandidate.builder()
                            .session(session)
                            .restaurant(candidate.restaurant())
                            .resultRank(i + 1)
                            .distanceMeters(candidate.distanceMeters())
                            .ratingContribution(breakdown.ratingContribution())
                            .distanceContribution(breakdown.distanceContribution())
                            .companionBonus(breakdown.companionBonus())
                            .totalScore(breakdown.totalScore())
                            .build();
                })
                .toList();
    }

    private record ScoredCandidate(
            Restaurant restaurant,
            double distanceMeters,
            RecommendationScoreCalculator.ScoreBreakdown breakdown
    ) {
    }
}
