package com.pickeat.pickeatbackend.domain.recommendation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pickeat.pickeatbackend.domain.member.entity.Member;
import com.pickeat.pickeatbackend.domain.member.repository.MemberRepository;
import com.pickeat.pickeatbackend.domain.recommendation.dto.RecommendationExclusionRequest;
import com.pickeat.pickeatbackend.domain.recommendation.dto.RecommendationRequest;
import com.pickeat.pickeatbackend.domain.recommendation.dto.RecommendationRequest.PriceRange;
import com.pickeat.pickeatbackend.domain.recommendation.dto.RecommendationResponse;
import com.pickeat.pickeatbackend.domain.recommendation.entity.CompanionType;
import com.pickeat.pickeatbackend.domain.recommendation.entity.ExclusionReason;
import com.pickeat.pickeatbackend.domain.recommendation.entity.RecommendationCandidate;
import com.pickeat.pickeatbackend.domain.recommendation.entity.RecommendationExclusion;
import com.pickeat.pickeatbackend.domain.recommendation.entity.RecommendationSession;
import com.pickeat.pickeatbackend.domain.recommendation.repository.RecommendationCandidateRepository;
import com.pickeat.pickeatbackend.domain.recommendation.repository.RecommendationExclusionRepository;
import com.pickeat.pickeatbackend.domain.recommendation.repository.RecommendationSessionRepository;
import com.pickeat.pickeatbackend.domain.restaurant.client.GooglePlaceResponse;
import com.pickeat.pickeatbackend.domain.restaurant.client.GooglePlacesClient;
import com.pickeat.pickeatbackend.domain.restaurant.entity.FoodCategory;
import com.pickeat.pickeatbackend.domain.restaurant.entity.Restaurant;
import com.pickeat.pickeatbackend.domain.restaurant.repository.RestaurantCandidate;
import com.pickeat.pickeatbackend.domain.restaurant.repository.RestaurantRepository;
import com.pickeat.pickeatbackend.domain.restaurant.service.RestaurantService;
import com.pickeat.pickeatbackend.domain.review.service.ReviewSummaryService;
import com.pickeat.pickeatbackend.domain.recommendation.exception.RecommendationErrorCode;
import com.pickeat.pickeatbackend.global.exception.BusinessException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.ResourceAccessException;

@ExtendWith(MockitoExtension.class)
class RecommendationServiceTest {

    @Mock
    private GooglePlacesClient googlePlacesClient;
    @Mock
    private RestaurantService restaurantService;
    @Mock
    private RestaurantRepository restaurantRepository;
    @Mock
    private RecommendationSessionRepository sessionRepository;
    @Mock
    private RecommendationCandidateRepository candidateRepository;
    @Mock
    private RecommendationExclusionRepository exclusionRepository;
    @Mock
    private MemberRepository memberRepository;
    @Mock
    private Member member;
    @Mock
    private ReviewSummaryService reviewSummaryService;

    private RecommendationService recommendationService;

    @BeforeEach
    void setUp() {
        recommendationService = serviceWithSeed(42);
    }

    private RecommendationService serviceWithSeed(long seed) {
        return new RecommendationService(
                googlePlacesClient, restaurantService, restaurantRepository, new RecommendationScoreCalculator(),
                sessionRepository, candidateRepository, exclusionRepository, memberRepository,
                reviewSummaryService, new TransactionTemplate(mock(PlatformTransactionManager.class)),
                new Random(seed));
    }

    private RecommendationRequest request(CompanionType companionType) {
        return new RecommendationRequest(Set.of(FoodCategory.KOREAN), companionType, null, 37.5, 127.0, null);
    }

    private RecommendationRequest requestWithPriceRange(BigDecimal min, BigDecimal max) {
        return new RecommendationRequest(
                Set.of(FoodCategory.KOREAN), CompanionType.DATE, new PriceRange(min, max), 37.5, 127.0, null);
    }

    private Restaurant restaurant(FoodCategory foodCategory, double rating, Boolean suitableForDate) {
        return Restaurant.builder()
                .name("식당")
                .foodCategory(foodCategory)
                .latitude(37.5)
                .longitude(127.0)
                .externalRating(java.math.BigDecimal.valueOf(rating))
                .externalRatingCount(100)
                .suitableForDate(suitableForDate)
                .build();
    }

    private Restaurant restaurantWithPrice(BigDecimal priceRangeStart, BigDecimal priceRangeEnd) {
        return Restaurant.builder()
                .name("식당")
                .foodCategory(FoodCategory.KOREAN)
                .latitude(37.5)
                .longitude(127.0)
                .externalRating(BigDecimal.valueOf(4.0))
                .priceRangeStart(priceRangeStart)
                .priceRangeEnd(priceRangeEnd)
                .build();
    }

    private Restaurant restaurantWithId(Long id, String name) {
        Restaurant restaurant = Restaurant.builder()
                .name(name)
                .foodCategory(FoodCategory.KOREAN)
                .latitude(37.5)
                .longitude(127.0)
                .externalRating(BigDecimal.valueOf(4.0))
                .build();
        ReflectionTestUtils.setField(restaurant, "id", id);
        return restaurant;
    }

    private RecommendationCandidate candidate(Restaurant restaurant, int resultRank) {
        return RecommendationCandidate.builder()
                .restaurant(restaurant)
                .resultRank(resultRank)
                .distanceMeters(100.0)
                .ratingContribution(0.5)
                .distanceContribution(0.3)
                .companionBonus(0.0)
                .totalScore(0.8)
                .build();
    }

    private RecommendationExclusion exclusionOf(Restaurant restaurant) {
        return RecommendationExclusion.builder()
                .restaurant(restaurant)
                .reason(ExclusionReason.WANT_DIFFERENT)
                .build();
    }

    private RecommendationSession sessionWithId(Long id) {
        RecommendationSession session = RecommendationSession.builder()
                .member(member).companionType(CompanionType.DATE).latitude(37.5).longitude(127.0)
                .foodCategories(Set.of(FoodCategory.KOREAN)).build();
        ReflectionTestUtils.setField(session, "id", id);
        return session;
    }

    private void stubPersistence() {
        when(memberRepository.getReferenceById(1L)).thenReturn(member);
        when(sessionRepository.save(any(RecommendationSession.class))).thenAnswer(inv -> inv.getArgument(0));
        when(candidateRepository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private void stubEmptyGoogleSearch() {
        when(googlePlacesClient.findNearbyRestaurants(
                eq(37.5), eq(127.0), eq(1000.0), eq(GooglePlacesClient.RankPreference.POPULARITY), anySet()))
                .thenReturn(List.of());
    }

    @Test
    @DisplayName("요청 카테고리와 다른 식당은 후보에서 제외된다")
    void excludesRestaurantsNotMatchingRequestedCategory() {
        stubPersistence();
        stubEmptyGoogleSearch();
        RestaurantCandidate matching = new RestaurantCandidate(restaurant(FoodCategory.KOREAN, 4.0, null), 1000);
        RestaurantCandidate notMatching = new RestaurantCandidate(restaurant(FoodCategory.JAPANESE, 5.0, null), 100);
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(List.of(matching, notMatching));

        RecommendationResponse response = recommendationService.recommend(request(CompanionType.DATE), 1L);

        assertThat(response.items()).hasSize(1);
        assertThat(response.items().get(0).foodCategory()).isEqualTo(FoodCategory.KOREAN);
    }

    @Test
    @DisplayName("원점수가 낮은 식당이 앞에 올 수 있고 응답 점수에는 거리 점수 차이만 반영된다")
    void returnsOriginalScoresInSampledOrder() {
        stubPersistence();
        stubEmptyGoogleSearch();
        RestaurantCandidate closer = new RestaurantCandidate(restaurantWithId(1L, "가까운 식당"), 200);
        RestaurantCandidate farther = new RestaurantCandidate(restaurantWithId(2L, "먼 식당"), 210);
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0))
                .thenReturn(List.of(farther, closer));

        RecommendationResponse response = serviceWithSeed(2).recommend(request(CompanionType.DATE), 1L);

        assertThat(response.items()).extracting(RecommendationResponse.Item::restaurantId)
                .containsExactly(2L, 1L);
        assertThat(response.items()).extracting(RecommendationResponse.Item::rank).containsExactly(1, 2);
        assertThat(response.items().getLast().score() - response.items().getFirst().score())
                .isCloseTo(0.002, org.assertj.core.api.Assertions.within(1e-9));
    }

    @Test
    @DisplayName("원점수 순위 16위 이하는 저장하지 않는다")
    void storesOnlyCandidatesFromTopFifteen() {
        stubPersistence();
        List<RestaurantCandidate> candidates = IntStream.rangeClosed(1, 25)
                .map(rank -> 26 - rank)
                .mapToObj(rank -> new RestaurantCandidate(restaurantWithId((long) rank, "식당" + rank), rank * 10))
                .toList();
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(candidates);
        ArgumentCaptor<List<RecommendationCandidate>> captor = ArgumentCaptor.forClass(List.class);

        serviceWithSeed(99).recommend(request(CompanionType.DATE), 1L);

        verify(candidateRepository).saveAll(captor.capture());
        assertThat(captor.getValue()).hasSize(10)
                .extracting(candidate -> candidate.getRestaurant().getId())
                .contains(15L)
                .allSatisfy(id -> assertThat(id).isBetween(1L, 15L));
    }

    @Test
    @DisplayName("시드가 달라지면 15곳 미만에서도 첫 추천 식당이 바뀔 수 있다")
    void changesFirstResultWithDifferentSeed() {
        stubPersistence();
        List<RestaurantCandidate> candidates = IntStream.rangeClosed(1, 12)
                .mapToObj(id -> parkingCandidate(id, 4.5, null))
                .toList();
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(candidates);
        RecommendationRequest request = request(CompanionType.DATE);

        RecommendationResponse first = serviceWithSeed(42).recommend(request, 1L);
        RecommendationResponse second = serviceWithSeed(99).recommend(request, 1L);

        assertThat(first.items()).hasSize(5);
        assertThat(second.items()).hasSize(5);
        assertThat(first.items().getFirst().restaurantId()).isNotEqualTo(second.items().getFirst().restaurantId());
    }

    @Test
    @DisplayName("원점수가 크게 앞서는 1위 식당은 고정된 시드 1000개 중 900회 이상 노출된다")
    void usuallyShowsCandidateWithClearlyHighestScore() {
        stubPersistence();
        List<RestaurantCandidate> candidates = IntStream.rangeClosed(1, 15)
                .mapToObj(id -> parkingCandidate(id, id == 1 ? 5.0 : 4.6, null))
                .toList();
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(candidates);
        RecommendationRequest request = request(CompanionType.DATE);

        long shown = new Random(42).longs(1000)
                .mapToObj(seed -> serviceWithSeed(seed).recommend(request, 1L))
                .filter(response -> response.items().stream().anyMatch(item -> item.restaurantId().equals(1L)))
                .count();

        assertThat(shown).isGreaterThanOrEqualTo(900L);
    }

    @Test
    @DisplayName("조건을 만족하는 후보가 없으면 빈 목록을 반환한다")
    void returnsEmptyItemsWhenNoCandidateMatches() {
        stubPersistence();
        stubEmptyGoogleSearch();
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(List.of());

        RecommendationResponse response = recommendationService.recommend(request(CompanionType.DATE), 1L);

        assertThat(response.items()).isEmpty();
    }

    @Test
    @DisplayName("후보가 5개보다 적으면 조회된 후보만 반환한다")
    void returnsAllCandidatesWhenFewerThanFiveExist() {
        stubPersistence();
        stubEmptyGoogleSearch();
        List<RestaurantCandidate> candidates = IntStream.rangeClosed(1, 4)
                .mapToObj(i -> new RestaurantCandidate(restaurant(FoodCategory.KOREAN, i, null), i * 100))
                .toList();
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(candidates);

        RecommendationResponse response = recommendationService.recommend(request(CompanionType.DATE), 1L);

        assertThat(response.items()).hasSize(4);
        assertThat(response.items()).extracting(RecommendationResponse.Item::rank)
                .containsExactly(1, 2, 3, 4);
    }

    @Test
    @DisplayName("영업시간이 있고 30분 뒤에 영업하지 않는 식당은 추천하지 않는다")
    void excludesRestaurantsClosedAtArrivalTime() {
        stubPersistence();
        stubEmptyGoogleSearch();
        Restaurant open = restaurant(FoodCategory.KOREAN, 4.0, null);
        Restaurant unknownHours = restaurant(FoodCategory.KOREAN, 4.0, null);
        Restaurant neverOpen = restaurant(FoodCategory.KOREAN, 5.0, null);
        open.updateOpeningHours(new int[] {0, 7 * 1440});
        neverOpen.updateOpeningHours(new int[] {100, 100});
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(List.of(
                new RestaurantCandidate(open, 200),
                new RestaurantCandidate(unknownHours, 200),
                new RestaurantCandidate(neverOpen, 100)));

        RecommendationResponse response = recommendationService.recommend(request(CompanionType.DATE), 1L);

        assertThat(response.items()).hasSize(2);
        assertThat(response.items()).extracting(RecommendationResponse.Item::externalRating)
                .containsOnly(BigDecimal.valueOf(4.0));
    }

    @Test
    @DisplayName("영업 중으로 확인된 식당을 점수가 더 높은 영업시간 미확인 식당보다 먼저 추천한다")
    void ranksKnownOpeningHoursAheadOfHigherScores() {
        stubPersistence();
        stubEmptyGoogleSearch();
        RestaurantCandidate emptyHours = parkingCandidate(2L, 4.0, null);
        emptyHours.restaurant().updateOpeningHours(new int[0]);
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(List.of(
                parkingCandidate(1L, 5.0, null),
                emptyHours,
                alwaysOpenCandidate(3L, 3.0, null)));

        RecommendationResponse response = recommendationService.recommend(request(CompanionType.DATE), 1L);

        assertThat(response.items().getFirst().restaurantId()).isEqualTo(3L);
        assertThat(response.items().subList(1, 3)).extracting(RecommendationResponse.Item::restaurantId)
                .containsExactlyInAnyOrder(1L, 2L);
        assertThat(response.items().getFirst().score()).isLessThan(response.items().getLast().score());
    }

    @Test
    @DisplayName("영업 중으로 확인된 식당이 5곳 미만이면 영업시간 미확인 식당으로 채운다")
    void fillsTopFiveWithUnknownOpeningHoursWhenNeeded() {
        stubPersistence();
        stubEmptyGoogleSearch();
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(List.of(
                parkingCandidate(1L, 5.0, null),
                alwaysOpenCandidate(2L, 3.5, null),
                parkingCandidate(3L, 4.5, null),
                alwaysOpenCandidate(4L, 3.0, null),
                parkingCandidate(5L, 4.0, null),
                alwaysOpenCandidate(6L, 3.2, null)));

        RecommendationResponse response = recommendationService.recommend(request(CompanionType.DATE), 1L);

        assertThat(response.items()).hasSize(5);
        assertThat(response.items().subList(0, 3)).extracting(RecommendationResponse.Item::restaurantId)
                .containsExactlyInAnyOrder(2L, 4L, 6L);
        assertThat(response.items().subList(3, 5)).extracting(RecommendationResponse.Item::restaurantId)
                .isSubsetOf(1L, 3L, 5L).doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("가중 랜덤 이후에도 주차 가능 여부와 영업시간 확인 여부의 우선순위를 유지한다")
    void storesCandidatesByParkingThenOpeningHours() {
        stubPersistence();
        stubEmptyGoogleSearch();
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(List.of(
                parkingCandidate(1L, 5.0, null),
                alwaysOpenCandidate(2L, 4.0, null),
                parkingCandidate(3L, 5.0, true),
                alwaysOpenCandidate(4L, 3.5, true),
                alwaysOpenCandidate(5L, 4.5, false),
                alwaysOpenCandidate(6L, 4.0, true),
                parkingCandidate(7L, 4.5, true)));
        ArgumentCaptor<List<RecommendationCandidate>> captor = ArgumentCaptor.forClass(List.class);

        RecommendationResponse response = recommendationService.recommend(requestWithParking(true), 1L);

        List<Long> visibleIds = response.items().stream().map(RecommendationResponse.Item::restaurantId).toList();
        verify(candidateRepository).saveAll(captor.capture());
        List<Long> savedIds = captor.getValue().stream().map(candidate -> candidate.getRestaurant().getId()).toList();
        assertThat(savedIds).hasSize(6);
        assertThat(savedIds.subList(0, 2)).containsExactlyInAnyOrder(4L, 6L);
        assertThat(savedIds.subList(2, 4)).containsExactlyInAnyOrder(3L, 7L);
        assertThat(savedIds.subList(4, 6)).containsExactly(2L, 1L);
        assertThat(visibleIds).containsExactlyElementsOf(savedIds.subList(0, 5));
        assertThat(captor.getValue()).extracting(RecommendationCandidate::getResultRank)
                .containsExactly(1, 2, 3, 4, 5, 6);
    }

    @Test
    @DisplayName("후보가 5개보다 많으면 부여된 순위의 상위 5개만 반환한다")
    void returnsOnlyTopFiveWhenMoreThanFiveCandidatesExist() {
        stubPersistence();
        stubEmptyGoogleSearch();
        List<RestaurantCandidate> candidates = IntStream.rangeClosed(0, 5)
                .mapToObj(i -> new RestaurantCandidate(restaurant(FoodCategory.KOREAN, i, null), 200))
                .toList();
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(candidates);

        RecommendationResponse response = recommendationService.recommend(request(CompanionType.DATE), 1L);

        assertThat(response.items()).hasSize(5);
        assertThat(response.items()).extracting(RecommendationResponse.Item::rank)
                .containsExactly(1, 2, 3, 4, 5);
    }

    @Test
    @DisplayName("동행 적합 식당이 불일치 식당보다 높은 점수를 받는다")
    void scoresCompanionMatchHigherThanMismatch() {
        stubPersistence();
        stubEmptyGoogleSearch();
        RestaurantCandidate suitable = new RestaurantCandidate(restaurant(FoodCategory.KOREAN, 3.0, true), 1000);
        RestaurantCandidate notSuitable = new RestaurantCandidate(restaurant(FoodCategory.KOREAN, 3.0, false), 1000);
        ReflectionTestUtils.setField(suitable.restaurant(), "id", 1L);
        ReflectionTestUtils.setField(notSuitable.restaurant(), "id", 2L);
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0))
                .thenReturn(List.of(notSuitable, suitable));

        RecommendationResponse response = recommendationService.recommend(request(CompanionType.DATE), 1L);

        double suitableScore = response.items().stream()
                .filter(item -> item.restaurantId().equals(1L)).findFirst().orElseThrow().score();
        double notSuitableScore = response.items().stream()
                .filter(item -> item.restaurantId().equals(2L)).findFirst().orElseThrow().score();
        assertThat(suitableScore).isGreaterThan(notSuitableScore);
    }

    @Test
    @DisplayName("Google에서 임시 휴업을 확인하면 기존 DB 후보도 이번 추천에서 제외한다")
    void omitsTemporarilyClosedDatabaseCandidate() {
        stubPersistence();
        Restaurant closed = restaurantWithId(1L, "임시 휴업 식당");
        ReflectionTestUtils.setField(closed, "googlePlaceId", "temporary");
        Restaurant open = restaurantWithId(2L, "영업 중인 식당");
        GooglePlaceResponse place = new GooglePlaceResponse("temporary", new GooglePlaceResponse.DisplayName("임시 휴업 식당", "ko"),
                null, new GooglePlaceResponse.Location(37.5, 127.0), null, null, null, List.of(), "korean_restaurant",
                List.of(), null, null, null, null, null, null, null, null, "CLOSED_TEMPORARILY");
        when(googlePlacesClient.findNearbyRestaurants(
                eq(37.5), eq(127.0), eq(1000.0), eq(GooglePlacesClient.RankPreference.POPULARITY), anySet()))
                .thenReturn(List.of(place));
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0))
                .thenReturn(List.of(new RestaurantCandidate(closed, 100), new RestaurantCandidate(open, 100)));

        RecommendationResponse response = recommendationService.recommend(request(CompanionType.DATE), 1L);

        assertThat(response.items()).hasSize(1);
        assertThat(response.items().getFirst().restaurantId()).isEqualTo(2L);
    }

    @Test
    @DisplayName("Google 검색 결과는 모두 upsert된다")
    void upsertsAllGoogleSearchResults() {
        stubPersistence();
        GooglePlaceResponse place = new GooglePlaceResponse(
                "place-1", new GooglePlaceResponse.DisplayName("맛집", "ko"), "주소",
                new GooglePlaceResponse.Location(37.5, 127.0), 4.5, 10, "uri", List.of(), "korean_restaurant");
        when(googlePlacesClient.findNearbyRestaurants(
                eq(37.5), eq(127.0), eq(1000.0), eq(GooglePlacesClient.RankPreference.POPULARITY), anySet()))
                .thenReturn(List.of(place));
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(List.of());

        recommendationService.recommend(request(CompanionType.DATE), 1L);

        verify(restaurantService).upsertFromGoogle(place, null);
    }

    @Test
    @DisplayName("Google 검색이 실패하면 DB 후보로 추천하고 다음 요청에서 다시 보충한다")
    void recommendsDatabaseCandidatesAndRetriesFillAfterGoogleFailure() {
        stubPersistence();
        when(googlePlacesClient.findNearbyRestaurants(
                eq(37.5), eq(127.0), eq(1000.0), eq(GooglePlacesClient.RankPreference.POPULARITY), anySet()))
                .thenThrow(new ResourceAccessException("timeout"));
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0))
                .thenReturn(candidatesOf(FoodCategory.KOREAN, 2));

        RecommendationResponse first = recommendationService.recommend(request(CompanionType.DATE), 1L);
        recommendationService.recommend(request(CompanionType.DATE), 1L);

        assertThat(first.items()).hasSize(2);
        verify(googlePlacesClient, times(2)).findNearbyRestaurants(
                eq(37.5), eq(127.0), eq(1000.0), eq(GooglePlacesClient.RankPreference.POPULARITY), anySet());
    }

    @Test
    @DisplayName("Google 검색이 실패하고 보여줄 후보도 없으면 빈 추천을 저장하지 않고 오류를 던진다")
    void throwsWithoutSavingSessionWhenGoogleFailsAndNoCandidateExists() {
        when(googlePlacesClient.findNearbyRestaurants(
                eq(37.5), eq(127.0), eq(1000.0), eq(GooglePlacesClient.RankPreference.POPULARITY), anySet()))
                .thenThrow(new ResourceAccessException("timeout"));
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(List.of());

        assertThatThrownBy(() -> recommendationService.recommend(request(CompanionType.DATE), 1L))
                .isInstanceOf(ResourceAccessException.class);
        verify(sessionRepository, never()).save(any());
    }

    @Test
    @DisplayName("검색어 검색만 실패하면 먼저 받은 장소 유형 검색 결과는 저장하고 남은 검색은 건너뛴다")
    void keepsNearbyResultsWhenKeywordSearchFails() {
        stubPersistence();
        GooglePlaceResponse ramen = googlePlace("ramen", "ramen_restaurant");
        when(googlePlacesClient.findNearbyRestaurants(
                eq(37.5), eq(127.0), eq(1000.0), eq(GooglePlacesClient.RankPreference.POPULARITY), anySet()))
                .thenReturn(List.of(ramen));
        when(googlePlacesClient.searchText(eq(37.5), eq(127.0), eq(1000.0), anyString()))
                .thenThrow(new ResourceAccessException("timeout"));
        // 처음에는 후보가 없고, 받은 식당을 저장한 뒤 재조회에서 나타난다.
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0))
                .thenReturn(List.of(), List.of(new RestaurantCandidate(restaurantWithId(7L, "보충 식당"), 100)));

        RecommendationResponse response = recommendationService.recommend(request(CompanionType.SOLO), 1L);

        assertThat(response.items()).extracting(RecommendationResponse.Item::restaurantId).containsExactly(7L);
        verify(restaurantService).upsertFromGoogle(ramen, null);
        verify(googlePlacesClient, times(1)).searchText(eq(37.5), eq(127.0), eq(1000.0), anyString());
    }

    @Test
    @DisplayName("다른 요청이 같은 식당을 먼저 저장해 충돌해도 나머지 식당을 저장하고 추천한다")
    void continuesWhenAnotherRequestSavedSamePlaceFirst() {
        stubPersistence();
        GooglePlaceResponse conflicted = googlePlace("conflicted", "korean_restaurant");
        GooglePlaceResponse next = googlePlace("next", "korean_restaurant");
        when(googlePlacesClient.findNearbyRestaurants(
                eq(37.5), eq(127.0), eq(1000.0), eq(GooglePlacesClient.RankPreference.POPULARITY), anySet()))
                .thenReturn(List.of(conflicted, next));
        when(restaurantService.upsertFromGoogle(conflicted, null))
                .thenThrow(new DataIntegrityViolationException("google_place_id"));
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0))
                .thenReturn(candidatesOf(FoodCategory.KOREAN, 2));

        RecommendationResponse response = recommendationService.recommend(request(CompanionType.DATE), 1L);

        assertThat(response.items()).hasSize(2);
        verify(restaurantService).upsertFromGoogle(next, null);
    }

    @Test
    @DisplayName("Google 주 유형이 50개를 넘으면 여러 요청으로 나누고 장소 ID 중복을 제거한다")
    void batchesGooglePrimaryTypesAndDeduplicatesPlaces() {
        stubPersistence();
        GooglePlaceResponse duplicate = new GooglePlaceResponse(
                "same-place", new GooglePlaceResponse.DisplayName("맛집", "ko"), "주소",
                new GooglePlaceResponse.Location(37.5, 127.0), 4.5, 10, "uri", List.of(), "thai_restaurant");
        when(googlePlacesClient.findNearbyRestaurants(
                eq(37.5), eq(127.0), eq(1000.0), eq(GooglePlacesClient.RankPreference.POPULARITY), anySet()))
                .thenReturn(List.of(duplicate));
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(List.of());

        RecommendationRequest otherRequest = new RecommendationRequest(
                Set.of(FoodCategory.OTHER), CompanionType.DATE, null, 37.5, 127.0, null);
        recommendationService.recommend(otherRequest, 1L);

        verify(googlePlacesClient, org.mockito.Mockito.times(2)).findNearbyRestaurants(
                eq(37.5), eq(127.0), eq(1000.0), eq(GooglePlacesClient.RankPreference.POPULARITY), anySet());
        verify(restaurantService).upsertFromGoogle(duplicate, null);
    }

    @Test
    @DisplayName("혼밥 Google 보충은 장소 유형 검색에 검색어 검색을 더하고 장소 ID 중복을 제거한다")
    void addsSoloKeywordSearchToGoogleFill() {
        stubPersistence();
        GooglePlaceResponse ramen = googlePlace("ramen", "ramen_restaurant");
        GooglePlaceResponse gukbap = googlePlace("gukbap", "korean_restaurant");
        when(googlePlacesClient.findNearbyRestaurants(
                eq(37.5), eq(127.0), eq(1000.0), eq(GooglePlacesClient.RankPreference.POPULARITY), anySet()))
                .thenReturn(List.of(ramen));
        when(googlePlacesClient.searchText(eq(37.5), eq(127.0), eq(1000.0), anyString()))
                .thenReturn(List.of(gukbap, ramen));
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(List.of());

        recommendationService.recommend(request(CompanionType.SOLO), 1L);

        verify(googlePlacesClient, org.mockito.Mockito.atLeastOnce())
                .searchText(eq(37.5), eq(127.0), eq(1000.0), anyString());
        verify(restaurantService, times(1)).upsertFromGoogle(ramen, null);
        verify(restaurantService, times(1)).upsertFromGoogle(eq(gukbap), org.mockito.ArgumentMatchers.notNull());
    }

    @Test
    @DisplayName("보충할 카테고리와 겹치는 검색어가 없으면(카페만 고른 혼밥) 검색어 검색을 하지 않는다")
    void skipsKeywordSearchWhenNoKeywordMatchesCategories() {
        stubPersistence();
        stubEmptyGoogleSearch();
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(List.of());

        recommendationService.recommend(new RecommendationRequest(
                Set.of(FoodCategory.CAFE_DESSERT), CompanionType.SOLO, null, 37.5, 127.0, null), 1L);

        verify(googlePlacesClient, never()).searchText(anyDouble(), anyDouble(), anyDouble(), anyString());
    }

    @Test
    @DisplayName("검색어 목록이 없는 동행은 검색어 검색을 하지 않는다")
    void skipsKeywordSearchForCompanionWithoutKeywords() {
        stubPersistence();
        stubEmptyGoogleSearch();
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(List.of());

        recommendationService.recommend(request(CompanionType.DATE), 1L);

        verify(googlePlacesClient, never()).searchText(anyDouble(), anyDouble(), anyDouble(), anyString());
    }

    @Test
    @DisplayName("검색어는 목록에서 중복 없이 1~2개를 고르고 목록이 비면 고르지 않는다")
    void picksOneOrTwoDistinctKeywords() {
        List<String> keywords = List.of("국밥", "덮밥");
        Random random = new Random(0);
        Set<Integer> sizes = new java.util.HashSet<>();
        for (int i = 0; i < 50; i++) {
            List<String> picked = RecommendationService.pickKeywords(keywords, random);
            assertThat(picked).doesNotHaveDuplicates().isSubsetOf(keywords).hasSizeBetween(1, 2);
            sizes.add(picked.size());
        }
        assertThat(sizes).containsExactlyInAnyOrder(1, 2);
        assertThat(RecommendationService.pickKeywords(List.of(), random)).isEmpty();
    }

    private GooglePlaceResponse googlePlace(String id, String primaryType) {
        return new GooglePlaceResponse(
                id, new GooglePlaceResponse.DisplayName(id, "ko"), "주소",
                new GooglePlaceResponse.Location(37.5, 127.0), 4.5, 10, "uri", List.of(), primaryType);
    }

    @Test
    @DisplayName("기존 세션을 다시 조회해도 영구 폐업 식당은 노출하지 않는다")
    void omitsPermanentlyClosedCandidateFromExistingSession() {
        Restaurant closed = restaurantWithId(1L, "폐업 식당");
        closed.updateGoogleBusinessStatus("CLOSED_PERMANENTLY");
        Restaurant open = restaurantWithId(2L, "영업 중인 식당");
        when(sessionRepository.findByIdAndMemberId(10L, 1L)).thenReturn(Optional.of(sessionWithId(10L)));
        when(candidateRepository.findBySessionIdOrderByResultRankAsc(10L))
                .thenReturn(List.of(candidate(closed, 1), candidate(open, 2)));

        RecommendationResponse response = recommendationService.getSession(10L, 1L);

        assertThat(response.items()).hasSize(1);
        assertThat(response.items().getFirst().restaurantId()).isEqualTo(2L);
    }

    @Test
    @DisplayName("세션 주인이 아니면 예외가 발생한다")
    void throwsWhenSessionOwnerMismatch() {
        when(sessionRepository.findByIdAndMemberId(10L, 1L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> recommendationService.getSession(10L, 1L))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("존재하지 않는 세션이면 예외가 발생한다")
    void throwsWhenSessionNotFound() {
        when(sessionRepository.findByIdAndMemberId(10L, 1L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> recommendationService.getSession(10L, 1L))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("제외 대상 세션이 없으면 예외가 발생한다")
    void throwsWhenExcludingFromMissingSession() {
        when(sessionRepository.findByIdAndMemberId(10L, 1L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> recommendationService.exclude(
                10L, 1L, new RecommendationExclusionRequest(100L, ExclusionReason.WANT_DIFFERENT)))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("세션 후보에 없는 식당을 제외하려 하면 예외가 발생한다")
    void throwsWhenExcludingRestaurantNotInSessionCandidates() {
        when(sessionRepository.findByIdAndMemberId(10L, 1L)).thenReturn(Optional.of(sessionWithId(10L)));
        when(candidateRepository.existsBySessionIdAndRestaurantId(10L, 100L)).thenReturn(false);

        assertThatThrownBy(() -> recommendationService.exclude(
                10L, 1L, new RecommendationExclusionRequest(100L, ExclusionReason.WANT_DIFFERENT)))
                .isInstanceOf(BusinessException.class);

        verify(exclusionRepository, never()).save(any());
    }

    @Test
    @DisplayName("제외한 식당은 다음 순위 후보로 대체되어 노출된다")
    void promotesNextCandidateWhenRestaurantExcluded() {
        RecommendationSession session = sessionWithId(10L);
        when(sessionRepository.findByIdAndMemberId(10L, 1L)).thenReturn(Optional.of(session));
        when(candidateRepository.existsBySessionIdAndRestaurantId(10L, 1L)).thenReturn(true);
        when(exclusionRepository.existsBySessionIdAndRestaurantId(10L, 1L)).thenReturn(false);

        List<RecommendationCandidate> stored = IntStream.rangeClosed(1, 6)
                .mapToObj(i -> candidate(restaurantWithId((long) i, "식당" + i), i))
                .toList();
        when(candidateRepository.findBySessionIdOrderByResultRankAsc(10L)).thenReturn(stored);
        // save() 이후 다시 조회했을 때 방금 제외한 식당이 보이는 상태를 흉내낸다(Mock이라 save가 저장소 상태를 바꾸지 않는다).
        when(exclusionRepository.findBySessionId(10L))
                .thenReturn(List.of(exclusionOf(stored.get(0).getRestaurant())));

        RecommendationResponse response = recommendationService.exclude(
                10L, 1L, new RecommendationExclusionRequest(1L, ExclusionReason.DISTANCE_TOO_FAR));

        verify(exclusionRepository).save(any(RecommendationExclusion.class));
        assertThat(response.items()).hasSize(5);
        assertThat(response.items().get(0).restaurantId()).isEqualTo(2L);
        assertThat(response.items().get(0).rank()).isEqualTo(1);
        assertThat(response.items()).extracting(RecommendationResponse.Item::restaurantId)
                .doesNotContain(1L);
    }

    @Test
    @DisplayName("이미 제외한 식당을 다시 제외해도 중복 저장하지 않는다")
    void isIdempotentWhenRestaurantAlreadyExcluded() {
        RecommendationSession session = sessionWithId(10L);
        when(sessionRepository.findByIdAndMemberId(10L, 1L)).thenReturn(Optional.of(session));
        when(candidateRepository.existsBySessionIdAndRestaurantId(10L, 1L)).thenReturn(true);
        when(exclusionRepository.existsBySessionIdAndRestaurantId(10L, 1L)).thenReturn(true);
        when(candidateRepository.findBySessionIdOrderByResultRankAsc(10L)).thenReturn(List.of());
        when(exclusionRepository.findBySessionId(10L)).thenReturn(List.of());

        recommendationService.exclude(10L, 1L, new RecommendationExclusionRequest(1L, ExclusionReason.WANT_DIFFERENT));

        verify(exclusionRepository, never()).save(any());
    }

    @Test
    @DisplayName("대체 후보가 소진되면 5개보다 적게 노출한다")
    void returnsFewerThanFiveWhenNoAlternatesRemain() {
        RecommendationSession session = sessionWithId(10L);
        when(sessionRepository.findByIdAndMemberId(10L, 1L)).thenReturn(Optional.of(session));
        when(candidateRepository.existsBySessionIdAndRestaurantId(10L, 1L)).thenReturn(true);
        when(exclusionRepository.existsBySessionIdAndRestaurantId(10L, 1L)).thenReturn(false);

        List<RecommendationCandidate> stored = IntStream.rangeClosed(1, 5)
                .mapToObj(i -> candidate(restaurantWithId((long) i, "식당" + i), i))
                .toList();
        when(candidateRepository.findBySessionIdOrderByResultRankAsc(10L)).thenReturn(stored);
        when(exclusionRepository.findBySessionId(10L))
                .thenReturn(List.of(exclusionOf(stored.get(0).getRestaurant())));

        RecommendationResponse response = recommendationService.exclude(
                10L, 1L, new RecommendationExclusionRequest(1L, ExclusionReason.PRICE_TOO_HIGH));

        assertThat(response.items()).hasSize(4);
    }

    @Test
    @DisplayName("데이트 추천에서는 프랜차이즈를 제외하고 예외 브랜드와 개인 식당만 남긴다")
    void excludesFranchisesForDate() {
        stubPersistence();
        stubEmptyGoogleSearch();
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(List.of(
                new RestaurantCandidate(restaurantWithId(1L, "새마을식당 홍대점"), 100),
                new RestaurantCandidate(restaurantWithId(2L, "본죽&비빔밥 연남점"), 200),
                new RestaurantCandidate(restaurantWithId(3L, "청기와타운 합정점"), 300),
                new RestaurantCandidate(restaurantWithId(4L, "연남동 한식당"), 400)));

        RecommendationResponse response = recommendationService.recommend(request(CompanionType.DATE), 1L);

        assertThat(response.items()).extracting(RecommendationResponse.Item::name)
                .containsExactlyInAnyOrder("청기와타운 합정점", "연남동 한식당");
    }

    @Test
    @DisplayName("데이트가 아닌 동행 유형에서는 프랜차이즈를 제외하지 않는다")
    void keepsFranchisesForOtherCompanionTypes() {
        stubPersistence();
        stubEmptyGoogleSearch();
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(List.of(
                new RestaurantCandidate(restaurantWithId(1L, "새마을식당 홍대점"), 100),
                new RestaurantCandidate(restaurantWithId(4L, "연남동 한식당"), 400)));

        RecommendationResponse response = recommendationService.recommend(request(CompanionType.SOLO), 1L);

        assertThat(response.items()).hasSize(2);
    }

    @Test
    @DisplayName("데이트 추천에서 프랜차이즈를 빼고 남은 후보가 10개 미만이면 Google로 보충한다")
    void callsGoogleWhenFranchiseFilterLeavesFewerThanTenCandidates() {
        stubPersistence();
        stubEmptyGoogleSearch();
        List<RestaurantCandidate> candidates = IntStream.rangeClosed(1, 10)
                .mapToObj(i -> new RestaurantCandidate(
                        restaurantWithId((long) i, i <= 3 ? "한신포차 " + i + "호점" : "개인 식당 " + i), i * 50))
                .toList();
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(candidates);

        RecommendationResponse response = recommendationService.recommend(request(CompanionType.DATE), 1L);

        verify(googlePlacesClient).findNearbyRestaurants(
                eq(37.5), eq(127.0), eq(1000.0), eq(GooglePlacesClient.RankPreference.POPULARITY), anySet());
        assertThat(response.items()).hasSize(5)
                .extracting(RecommendationResponse.Item::name).allMatch(name -> name.startsWith("개인 식당"));
    }

    @Test
    @DisplayName("보조 카테고리가 요청 카테고리와 맞는 식당도 후보에 포함한다")
    void includesRestaurantsMatchingSecondaryCategory() {
        stubPersistence();
        stubEmptyGoogleSearch();
        Restaurant chicken = restaurantNamed("교촌치킨 연남점", FoodCategory.KOREAN);
        chicken.updateSecondaryFoodCategory(FoodCategory.PUB_BAR);
        Restaurant korean = restaurantNamed("연남동 한식당", FoodCategory.KOREAN);
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(List.of(
                new RestaurantCandidate(chicken, 100), new RestaurantCandidate(korean, 200)));
        RecommendationRequest pubRequest = new RecommendationRequest(
                Set.of(FoodCategory.PUB_BAR), CompanionType.GROUP, null, 37.5, 127.0, null);

        RecommendationResponse response = recommendationService.recommend(pubRequest, 1L);

        assertThat(response.items()).extracting(RecommendationResponse.Item::name).containsExactly("교촌치킨 연남점");
    }

    @Test
    @DisplayName("팀이 입력한 적합도가 없으면 이름의 메뉴 키워드로 동행 가산점을 준다")
    void givesCompanionBonusFromNameHintWhenSuitabilityUnknown() {
        stubPersistence();
        stubEmptyGoogleSearch();
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(List.of(
                new RestaurantCandidate(restaurantNamed("연남동 한식당", FoodCategory.KOREAN), 100),
                new RestaurantCandidate(restaurantNamed("연남 파스타", FoodCategory.KOREAN), 100)));

        RecommendationResponse response = recommendationService.recommend(request(CompanionType.DATE), 1L);

        // 평점과 거리가 같으므로 점수 차이는 동행 가산점(0.1)에서만 나온다.
        double pastaScore = response.items().stream()
                .filter(item -> item.name().equals("연남 파스타")).findFirst().orElseThrow().score();
        double koreanScore = response.items().stream()
                .filter(item -> item.name().equals("연남동 한식당")).findFirst().orElseThrow().score();
        assertThat(pastaScore - koreanScore).isCloseTo(0.1, org.assertj.core.api.Assertions.within(1e-9));
    }

    @Test
    @DisplayName("팀이 부적합으로 입력한 식당은 이름 키워드가 있어도 가산점을 주지 않는다")
    void keepsTeamEnteredSuitabilityOverNameHint() {
        stubPersistence();
        stubEmptyGoogleSearch();
        Restaurant pasta = restaurantNamed("연남 파스타", FoodCategory.KOREAN);
        ReflectionTestUtils.setField(pasta, "suitableForDate", false);
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(List.of(
                new RestaurantCandidate(restaurantNamed("연남동 한식당", FoodCategory.KOREAN), 100),
                new RestaurantCandidate(pasta, 100)));

        RecommendationResponse response = recommendationService.recommend(request(CompanionType.DATE), 1L);

        assertThat(response.items().get(0).score()).isEqualTo(response.items().get(1).score());
    }

    @Test
    @DisplayName("DB 유효 후보가 10개 이상이면 Google을 호출하지 않는다")
    void skipsGoogleWhenTenOrMoreValidDbCandidatesExist() {
        stubPersistence();
        List<RestaurantCandidate> candidates = IntStream.rangeClosed(1, 10)
                .mapToObj(i -> new RestaurantCandidate(restaurant(FoodCategory.KOREAN, i % 5 + 1.0, null), i * 100))
                .toList();
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(candidates);

        RecommendationResponse response = recommendationService.recommend(request(CompanionType.DATE), 1L);

        verify(googlePlacesClient, never()).findNearbyRestaurants(
                anyDouble(), anyDouble(), anyDouble(), any(GooglePlacesClient.RankPreference.class), anySet());
        assertThat(response.items()).hasSize(5);
    }

    private Restaurant restaurantNamed(String name, FoodCategory foodCategory) {
        return Restaurant.builder()
                .name(name)
                .foodCategory(foodCategory)
                .latitude(37.5)
                .longitude(127.0)
                .externalRating(BigDecimal.valueOf(4.0))
                .build();
    }

    private List<RestaurantCandidate> candidatesOf(FoodCategory foodCategory, int count) {
        return IntStream.rangeClosed(1, count)
                .mapToObj(i -> new RestaurantCandidate(restaurantNamed("식당", foodCategory), i * 50))
                .toList();
    }

    @Test
    @DisplayName("합계가 10개 이상이어도 후보가 5개 미만인 카테고리는 그 카테고리만 Google로 보충한다")
    @SuppressWarnings("unchecked")
    void fillsOnlyCategoriesWithFewerThanFiveCandidates() {
        stubPersistence();
        stubEmptyGoogleSearch();
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0))
                .thenReturn(candidatesOf(FoodCategory.JAPANESE, 12));
        RecommendationRequest mixedRequest = new RecommendationRequest(
                Set.of(FoodCategory.JAPANESE, FoodCategory.KOREAN), CompanionType.SOLO, null, 37.5, 127.0, null);

        recommendationService.recommend(mixedRequest, 1L);

        ArgumentCaptor<Set<String>> types = ArgumentCaptor.forClass(Set.class);
        verify(googlePlacesClient).findNearbyRestaurants(
                eq(37.5), eq(127.0), eq(1000.0), eq(GooglePlacesClient.RankPreference.POPULARITY), types.capture());
        assertThat(types.getValue())
                .containsExactlyInAnyOrderElementsOf(FoodCategory.toGooglePrimaryTypes(Set.of(FoodCategory.KOREAN)));
    }

    @Test
    @DisplayName("요청한 카테고리마다 후보가 5개 이상이면 Google을 호출하지 않는다")
    void skipsGoogleWhenEveryRequestedCategoryHasFiveCandidates() {
        stubPersistence();
        List<RestaurantCandidate> candidates = new java.util.ArrayList<>(candidatesOf(FoodCategory.JAPANESE, 5));
        candidates.addAll(candidatesOf(FoodCategory.KOREAN, 5));
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(candidates);
        RecommendationRequest mixedRequest = new RecommendationRequest(
                Set.of(FoodCategory.JAPANESE, FoodCategory.KOREAN), CompanionType.SOLO, null, 37.5, 127.0, null);

        recommendationService.recommend(mixedRequest, 1L);

        verify(googlePlacesClient, never()).findNearbyRestaurants(
                anyDouble(), anyDouble(), anyDouble(), any(GooglePlacesClient.RankPreference.class), anySet());
    }

    @Test
    @DisplayName("같은 구역·카테고리를 방금 보충했으면 후보가 여전히 부족해도 Google을 다시 호출하지 않는다")
    void doesNotCallGoogleAgainForRecentlyFilledAreaAndCategory() {
        stubPersistence();
        stubEmptyGoogleSearch();
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0))
                .thenReturn(candidatesOf(FoodCategory.KOREAN, 2));

        recommendationService.recommend(request(CompanionType.SOLO), 1L);
        recommendationService.recommend(request(CompanionType.SOLO), 1L);

        verify(googlePlacesClient, times(1)).findNearbyRestaurants(
                eq(37.5), eq(127.0), eq(1000.0), eq(GooglePlacesClient.RankPreference.POPULARITY), anySet());
    }

    @Test
    @DisplayName("DB 유효 후보가 10개 미만이면 Google을 호출해 보충한 뒤 DB를 다시 조회한다")
    void callsGoogleAndRequeriesWhenFewerThanTenValidDbCandidatesExist() {
        stubPersistence();
        GooglePlaceResponse place = new GooglePlaceResponse(
                "place-1", new GooglePlaceResponse.DisplayName("맛집", "ko"), "주소",
                new GooglePlaceResponse.Location(37.5, 127.0), 4.5, 10, "uri", List.of(), "korean_restaurant");
        when(googlePlacesClient.findNearbyRestaurants(
                eq(37.5), eq(127.0), eq(1000.0), eq(GooglePlacesClient.RankPreference.POPULARITY), anySet()))
                .thenReturn(List.of(place));
        List<RestaurantCandidate> initial = IntStream.rangeClosed(1, 3)
                .mapToObj(i -> new RestaurantCandidate(restaurant(FoodCategory.KOREAN, i, null), i * 100))
                .toList();
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(initial);

        recommendationService.recommend(request(CompanionType.DATE), 1L);

        verify(restaurantService).upsertFromGoogle(place, null);
        verify(restaurantRepository, times(2)).findWithinRadius(37.5, 127.0, 1000.0);
    }

    @Test
    @DisplayName("유효 후보가 10개보다 많으면 상위 10개까지 저장하고 응답은 상위 5개만 반환한다")
    void storesUpToTenCandidatesButReturnsOnlyTopFive() {
        stubPersistence();
        List<RestaurantCandidate> candidates = IntStream.rangeClosed(1, 12)
                .mapToObj(i -> new RestaurantCandidate(restaurant(FoodCategory.KOREAN, i % 5 + 0.5, null), i * 100))
                .toList();
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(candidates);
        ArgumentCaptor<List<RecommendationCandidate>> captor = ArgumentCaptor.forClass(List.class);

        RecommendationResponse response = recommendationService.recommend(request(CompanionType.DATE), 1L);

        verify(candidateRepository).saveAll(captor.capture());
        assertThat(captor.getValue()).hasSize(10);
        assertThat(response.items()).hasSize(5);
    }

    @Test
    @DisplayName("가격대를 생략하면 가격 정보가 없는 식당도 포함된다")
    void includesRestaurantsWithoutPriceInfoWhenPriceRangeOmitted() {
        stubPersistence();
        stubEmptyGoogleSearch();
        RestaurantCandidate noPriceInfo = new RestaurantCandidate(restaurantWithPrice(null, null), 100);
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(List.of(noPriceInfo));

        RecommendationResponse response = recommendationService.recommend(request(CompanionType.DATE), 1L);

        assertThat(response.items()).hasSize(1);
    }

    @Test
    @DisplayName("가격대를 지정하면 가격 정보가 없는 식당은 제외된다")
    void excludesRestaurantsWithoutPriceInfoWhenPriceRangeSpecified() {
        stubPersistence();
        stubEmptyGoogleSearch();
        RestaurantCandidate noPriceInfo = new RestaurantCandidate(restaurantWithPrice(null, null), 100);
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(List.of(noPriceInfo));

        RecommendationResponse response = recommendationService.recommend(
                requestWithPriceRange(BigDecimal.valueOf(10000), BigDecimal.valueOf(30000)), 1L);

        assertThat(response.items()).isEmpty();
    }

    @Test
    @DisplayName("요청 가격대와 식당 가격대가 겹치면 포함된다")
    void includesRestaurantsWithOverlappingPriceRange() {
        stubPersistence();
        stubEmptyGoogleSearch();
        RestaurantCandidate overlapping = new RestaurantCandidate(
                restaurantWithPrice(BigDecimal.valueOf(20000), BigDecimal.valueOf(50000)), 100);
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(List.of(overlapping));

        RecommendationResponse response = recommendationService.recommend(
                requestWithPriceRange(BigDecimal.valueOf(10000), BigDecimal.valueOf(30000)), 1L);

        assertThat(response.items()).hasSize(1);
    }

    @Test
    @DisplayName("요청 가격대와 식당 가격대가 겹치지 않으면 제외된다")
    void excludesRestaurantsWithNonOverlappingPriceRange() {
        stubPersistence();
        stubEmptyGoogleSearch();
        RestaurantCandidate tooExpensive = new RestaurantCandidate(
                restaurantWithPrice(BigDecimal.valueOf(50000), BigDecimal.valueOf(80000)), 100);
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(List.of(tooExpensive));

        RecommendationResponse response = recommendationService.recommend(
                requestWithPriceRange(BigDecimal.valueOf(10000), BigDecimal.valueOf(30000)), 1L);

        assertThat(response.items()).isEmpty();
    }

    @Test
    @DisplayName("세션에 요청한 가격대를 저장한다")
    void savesPriceRangeOnSession() {
        stubPersistence();
        stubEmptyGoogleSearch();
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(List.of());
        ArgumentCaptor<RecommendationSession> captor = ArgumentCaptor.forClass(RecommendationSession.class);

        recommendationService.recommend(
                requestWithPriceRange(BigDecimal.valueOf(10000), BigDecimal.valueOf(30000)), 1L);

        verify(sessionRepository).save(captor.capture());
        assertThat(captor.getValue().getPriceRangeMin()).isEqualByComparingTo(BigDecimal.valueOf(10000));
        assertThat(captor.getValue().getPriceRangeMax()).isEqualByComparingTo(BigDecimal.valueOf(30000));
    }

    @Test
    @DisplayName("수도권·부산은 1km, 그 외 지역은 5km 반경을 쓴다")
    void usesOneKmInMetropolitanAreaAndBusanAndFiveKmElsewhere() {
        assertThat(RecommendationService.searchRadiusMeters(37.5665, 126.9780)).isEqualTo(1000.0); // 서울
        assertThat(RecommendationService.searchRadiusMeters(37.4563, 126.7052)).isEqualTo(1000.0); // 인천
        assertThat(RecommendationService.searchRadiusMeters(37.2636, 127.0286)).isEqualTo(1000.0); // 수원
        assertThat(RecommendationService.searchRadiusMeters(35.1796, 129.0756)).isEqualTo(1000.0); // 부산
        assertThat(RecommendationService.searchRadiusMeters(36.3504, 127.3845)).isEqualTo(5000.0); // 대전
        assertThat(RecommendationService.searchRadiusMeters(35.8714, 128.6014)).isEqualTo(5000.0); // 대구
        assertThat(RecommendationService.searchRadiusMeters(37.8813, 127.7298)).isEqualTo(5000.0); // 춘천
    }

    @Test
    @DisplayName("반경을 고르지 않으면 지역 기본 반경과 선택지를 응답한다")
    void returnsDefaultRadiusAndOptionsWhenRadiusOmitted() {
        stubPersistence();
        stubEmptyGoogleSearch();
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(List.of());

        RecommendationResponse response = recommendationService.recommend(request(CompanionType.DATE), 1L);

        assertThat(response.radiusMeters()).isEqualTo(1000);
        assertThat(response.radiusOptions()).containsExactly(500, 1000, 2000);
    }

    @Test
    @DisplayName("고른 반경으로 DB·Google을 조회하고 세션에 저장한다")
    void searchesAndStoresRequestedRadius() {
        stubPersistence();
        when(googlePlacesClient.findNearbyRestaurants(
                eq(37.5), eq(127.0), eq(2000.0), eq(GooglePlacesClient.RankPreference.POPULARITY), anySet()))
                .thenReturn(List.of());
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 2000.0)).thenReturn(List.of());
        RecommendationRequest request = new RecommendationRequest(
                Set.of(FoodCategory.KOREAN), CompanionType.DATE, null, 37.5, 127.0, 2000);

        RecommendationResponse response = recommendationService.recommend(request, 1L);

        ArgumentCaptor<RecommendationSession> captor = ArgumentCaptor.forClass(RecommendationSession.class);
        verify(sessionRepository).save(captor.capture());
        assertThat(captor.getValue().getRadiusMeters()).isEqualTo(2000);
        assertThat(response.radiusMeters()).isEqualTo(2000);
        assertThat(response.radiusOptions()).containsExactly(500, 1000, 2000);
    }

    @Test
    @DisplayName("그 지역 선택지에 없는 반경은 400 RECOMMENDATION_003으로 거부한다")
    void rejectsRadiusOutsideRegionalOptions() {
        RecommendationRequest seoulFiveKm = new RecommendationRequest(
                Set.of(FoodCategory.KOREAN), CompanionType.DATE, null, 37.5, 127.0, 5000);

        assertThatThrownBy(() -> recommendationService.recommend(seoulFiveKm, 1L))
                .isInstanceOf(BusinessException.class)
                .hasMessage(RecommendationErrorCode.INVALID_RADIUS.getMessage());
        verify(restaurantRepository, never()).findWithinRadius(anyDouble(), anyDouble(), anyDouble());
        verify(sessionRepository, never()).save(any());
    }

    @Test
    @DisplayName("반경이 저장되지 않은 이전 세션은 지역 기본 반경으로 응답한다")
    void returnsDefaultRadiusForLegacySession() {
        when(sessionRepository.findByIdAndMemberId(10L, 1L)).thenReturn(Optional.of(sessionWithId(10L)));
        when(candidateRepository.findBySessionIdOrderByResultRankAsc(10L)).thenReturn(List.of());
        when(exclusionRepository.findBySessionId(10L)).thenReturn(List.of());

        RecommendationResponse response = recommendationService.getSession(10L, 1L);

        assertThat(response.radiusMeters()).isEqualTo(1000);
        assertThat(response.radiusOptions()).containsExactly(500, 1000, 2000);
    }

    private RecommendationRequest requestWithParking(Boolean parkingRequired) {
        return new RecommendationRequest(
                Set.of(FoodCategory.KOREAN), CompanionType.DATE, null, 37.5, 127.0, null, parkingRequired);
    }

    private RestaurantCandidate parkingCandidate(long id, double rating, Boolean parkingAvailable) {
        Restaurant restaurant = Restaurant.builder()
                .name("식당" + id)
                .foodCategory(FoodCategory.KOREAN)
                .latitude(37.5)
                .longitude(127.0)
                .externalRating(BigDecimal.valueOf(rating))
                .externalRatingCount(100)
                .parkingAvailable(parkingAvailable)
                .build();
        ReflectionTestUtils.setField(restaurant, "id", id);
        return new RestaurantCandidate(restaurant, 200);
    }

    private RestaurantCandidate alwaysOpenCandidate(long id, double rating, Boolean parkingAvailable) {
        RestaurantCandidate candidate = parkingCandidate(id, rating, parkingAvailable);
        candidate.restaurant().updateOpeningHours(new int[] {0, 7 * 1440});
        return candidate;
    }

    @Test
    @DisplayName("주차 조건을 켜면 주차 불가 식당은 빼고 주차 가능 식당을 점수와 관계없이 모름 식당보다 앞에 둔다")
    void excludesNoParkingAndPrioritizesParkingWhenParkingRequired() {
        stubPersistence();
        stubEmptyGoogleSearch();
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(List.of(
                parkingCandidate(1L, 5.0, null),
                parkingCandidate(2L, 4.8, false),
                parkingCandidate(3L, 2.0, true),
                parkingCandidate(4L, 4.0, null),
                parkingCandidate(5L, 3.0, true)));
        ArgumentCaptor<RecommendationSession> sessionCaptor = ArgumentCaptor.forClass(RecommendationSession.class);

        RecommendationResponse response = recommendationService.recommend(requestWithParking(true), 1L);

        assertThat(response.items()).hasSize(4);
        assertThat(response.items().subList(0, 2)).extracting(RecommendationResponse.Item::restaurantId)
                .containsExactlyInAnyOrder(3L, 5L);
        assertThat(response.items().subList(2, 4)).extracting(RecommendationResponse.Item::restaurantId)
                .containsExactlyInAnyOrder(1L, 4L);
        assertThat(response.items()).extracting(RecommendationResponse.Item::parkingAvailable)
                .containsExactly(true, true, null, null);
        assertThat(response.parkingRequired()).isTrue();
        verify(sessionRepository).save(sessionCaptor.capture());
        assertThat(sessionCaptor.getValue().isParkingRequired()).isTrue();
    }

    @Test
    @DisplayName("주차 조건이 false이거나 생략되면 주차 가능 식당을 우선하지 않는다")
    void ignoresParkingPriorityWhenParkingNotRequired() {
        stubPersistence();
        stubEmptyGoogleSearch();
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(List.of(
                parkingCandidate(1L, 4.5, null),
                parkingCandidate(2L, 4.5, false),
                parkingCandidate(3L, 4.5, true)));

        RecommendationResponse omitted = serviceWithSeed(42).recommend(request(CompanionType.DATE), 1L);
        RecommendationResponse explicitFalse = serviceWithSeed(42).recommend(requestWithParking(false), 1L);

        assertThat(omitted.items()).extracting(RecommendationResponse.Item::restaurantId)
                .containsExactly(1L, 2L, 3L);
        assertThat(explicitFalse.items()).isEqualTo(omitted.items());
        assertThat(omitted.parkingRequired()).isFalse();
        assertThat(explicitFalse.parkingRequired()).isFalse();
    }

    @Test
    @DisplayName("주차 조건을 켜면 저장하는 상위 10개 후보도 주차 가능 식당이 앞 순위를 받는다")
    void storesParkingCandidatesFirstForReplacement() {
        stubPersistence();
        List<RestaurantCandidate> candidates = new java.util.ArrayList<>(IntStream.rangeClosed(1, 10)
                .mapToObj(i -> parkingCandidate(i, 5.0, null))
                .toList());
        candidates.add(parkingCandidate(11L, 2.0, true));
        candidates.add(parkingCandidate(12L, 3.0, true));
        when(restaurantRepository.findWithinRadius(37.5, 127.0, 1000.0)).thenReturn(candidates);
        ArgumentCaptor<List<RecommendationCandidate>> captor = ArgumentCaptor.forClass(List.class);

        recommendationService.recommend(requestWithParking(true), 1L);

        verify(candidateRepository).saveAll(captor.capture());
        assertThat(captor.getValue()).hasSize(10);
        assertThat(captor.getValue().subList(0, 2)).extracting(candidate -> candidate.getRestaurant().getId())
                .containsExactlyInAnyOrder(11L, 12L);
    }
}
