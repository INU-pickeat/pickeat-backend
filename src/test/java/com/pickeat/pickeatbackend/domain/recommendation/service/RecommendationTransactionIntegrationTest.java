package com.pickeat.pickeatbackend.domain.recommendation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.Mockito.when;

import com.pickeat.pickeatbackend.domain.member.entity.Member;
import com.pickeat.pickeatbackend.domain.member.repository.MemberRepository;
import com.pickeat.pickeatbackend.domain.recommendation.dto.RecommendationRequest;
import com.pickeat.pickeatbackend.domain.recommendation.dto.RecommendationResponse;
import com.pickeat.pickeatbackend.domain.recommendation.entity.CompanionType;
import com.pickeat.pickeatbackend.domain.restaurant.client.GooglePlaceResponse;
import com.pickeat.pickeatbackend.domain.restaurant.client.GooglePlacesClient;
import com.pickeat.pickeatbackend.domain.restaurant.entity.FoodCategory;
import com.zaxxer.hikari.HikariDataSource;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

// 실제 커밋 경계를 확인하므로 @Transactional 롤백을 쓰지 않고 넣은 데이터를 직접 지운다.
@SpringBootTest
class RecommendationTransactionIntegrationTest {

    // 로컬 데이터와 겹치지 않는 좌표. 보충 쿨다운이 구역별로 메모리에 남으므로 테스트마다 다른 위도를 쓴다.
    private static final double CONNECTION_TEST_LATITUDE = 10.0;
    private static final double CONCURRENCY_TEST_LATITUDE = 20.0;
    private static final double LONGITUDE = 10.0;

    @Autowired RecommendationService recommendationService;
    @Autowired MemberRepository memberRepository;
    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired DataSource dataSource;
    @MockitoBean GooglePlacesClient googlePlacesClient;

    private final String prefix = "recommend-tx-" + UUID.randomUUID();
    private Long memberId;

    @BeforeEach
    void setUp() {
        memberId = memberRepository.saveAndFlush(Member.builder()
                .email(prefix + "@pickeat.com").password("encoded").nickname("추천테스트").build()).getId();
    }

    @AfterEach
    void tearDown() {
        String sessions = "(SELECT id FROM recommendation_sessions WHERE member_id = ?)";
        jdbcTemplate.update("DELETE FROM recommendation_candidates WHERE session_id IN " + sessions, memberId);
        jdbcTemplate.update("DELETE FROM recommendation_session_food_categories WHERE session_id IN " + sessions, memberId);
        jdbcTemplate.update("DELETE FROM recommendation_sessions WHERE member_id = ?", memberId);
        jdbcTemplate.update("DELETE FROM restaurants WHERE google_place_id LIKE ?", prefix + "%");
        jdbcTemplate.update("DELETE FROM members WHERE id = ?", memberId);
    }

    @Test
    @DisplayName("Google 응답을 기다리는 동안 DB 커넥션을 잡지 않고, 받은 식당과 추천 세션을 저장한다")
    void releasesConnectionWhileWaitingForGoogle() throws Exception {
        HikariDataSource pool = dataSource.unwrap(HikariDataSource.class);
        AtomicInteger activeDuringGoogleCall = new AtomicInteger(-1);
        when(googlePlacesClient.findNearbyRestaurants(anyDouble(), anyDouble(), anyDouble(), any(), anySet()))
                .thenAnswer(invocation -> {
                    activeDuringGoogleCall.set(pool.getHikariPoolMXBean().getActiveConnections());
                    return places(CONNECTION_TEST_LATITUDE, 3);
                });

        RecommendationResponse response = recommendationService.recommend(request(CONNECTION_TEST_LATITUDE), memberId);

        assertThat(activeDuringGoogleCall).hasValue(0);
        assertThat(response.items()).hasSize(3);
        assertThat(recommendationService.getSession(response.sessionId(), memberId).items())
                .extracting(RecommendationResponse.Item::restaurantId)
                .containsExactlyElementsOf(response.items().stream()
                        .map(RecommendationResponse.Item::restaurantId).toList());
    }

    @Test
    @DisplayName("같은 신규 식당을 두 요청이 동시에 저장해도 둘 다 추천에 성공하고 식당은 한 번만 저장된다")
    void recommendsForBothRequestsSavingSameNewPlaces() throws Exception {
        CyclicBarrier bothSearched = new CyclicBarrier(2);
        when(googlePlacesClient.findNearbyRestaurants(anyDouble(), anyDouble(), anyDouble(), any(), anySet()))
                .thenAnswer(invocation -> {
                    bothSearched.await(10, TimeUnit.SECONDS);
                    return places(CONCURRENCY_TEST_LATITUDE, 20);
                });

        try (var executor = Executors.newFixedThreadPool(2)) {
            RecommendationRequest request = request(CONCURRENCY_TEST_LATITUDE);
            var first = executor.submit(() -> recommendationService.recommend(request, memberId));
            var second = executor.submit(() -> recommendationService.recommend(request, memberId));

            assertThat(first.get(30, TimeUnit.SECONDS).items()).hasSize(5);
            assertThat(second.get(30, TimeUnit.SECONDS).items()).hasSize(5);
        }
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM restaurants WHERE google_place_id LIKE ?", Integer.class, prefix + "%"))
                .isEqualTo(20);
    }

    private RecommendationRequest request(double latitude) {
        return new RecommendationRequest(
                Set.of(FoodCategory.KOREAN), CompanionType.DATE, null, latitude, LONGITUDE, null);
    }

    private List<GooglePlaceResponse> places(double latitude, int count) {
        return IntStream.range(0, count)
                .mapToObj(i -> new GooglePlaceResponse(
                        prefix + "-" + i, new GooglePlaceResponse.DisplayName("동시 저장 식당 " + i, "ko"), "주소",
                        new GooglePlaceResponse.Location(latitude, LONGITUDE), 4.5, 10, "uri", List.of(),
                        "korean_restaurant"))
                .toList();
    }
}
