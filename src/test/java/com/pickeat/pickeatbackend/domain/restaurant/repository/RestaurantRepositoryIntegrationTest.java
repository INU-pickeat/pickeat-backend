package com.pickeat.pickeatbackend.domain.restaurant.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.pickeat.pickeatbackend.domain.restaurant.client.GooglePlaceResponse;
import com.pickeat.pickeatbackend.domain.restaurant.entity.DataProvider;
import com.pickeat.pickeatbackend.domain.restaurant.entity.Restaurant;
import com.pickeat.pickeatbackend.domain.restaurant.service.RestaurantService;
import jakarta.persistence.EntityManager;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Limit;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
class RestaurantRepositoryIntegrationTest {

    private static final double CENTER_LATITUDE = 37.58;
    private static final double CENTER_LONGITUDE = 127.0;

    @Autowired
    private RestaurantRepository restaurantRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager entityManager;

    @Test
    @DisplayName("반경 5km 밖의 식당은 제외되고 안쪽은 포함된다")
    void excludesRestaurantsOutsideFiveKilometerRadius() {
        double[] inside = pointAtDistance(4999);
        double[] outside = pointAtDistance(5001);
        insertRestaurant("경계_안쪽", inside[0], inside[1]);
        insertRestaurant("경계_바깥쪽", outside[0], outside[1]);

        List<RestaurantCandidate> candidates =
                restaurantRepository.findWithinRadius(CENTER_LATITUDE, CENTER_LONGITUDE, 5000);

        assertThat(candidates).extracting(c -> c.restaurant().getName())
                .contains("경계_안쪽")
                .doesNotContain("경계_바깥쪽");
    }

    @Test
    @DisplayName("가까운 식당부터 거리순으로 정렬된다")
    void ordersRestaurantsByDistanceAscending() {
        double[] far = pointAtDistance(4000);
        double[] near = pointAtDistance(1000);
        insertRestaurant("먼_식당", far[0], far[1]);
        insertRestaurant("가까운_식당", near[0], near[1]);

        List<RestaurantCandidate> candidates =
                restaurantRepository.findWithinRadius(CENTER_LATITUDE, CENTER_LONGITUDE, 5000);

        List<RestaurantCandidate> insertedCandidates = candidates.stream()
                .filter(candidate -> candidate.restaurant().getName().equals("가까운_식당")
                        || candidate.restaurant().getName().equals("먼_식당"))
                .toList();

        assertThat(insertedCandidates).extracting(c -> c.restaurant().getName())
                .containsExactly("가까운_식당", "먼_식당");
        assertThat(insertedCandidates.get(0).distanceMeters())
                .isLessThan(insertedCandidates.get(1).distanceMeters());
    }

    @Test
    @DisplayName("반경 안에 후보가 없어도 자동으로 넓히지 않는다")
    void doesNotAutoExpandRadiusWhenNoCandidates() {
        double[] withinFiveKm = pointAtDistance(3000);
        insertRestaurant("5km_이내_식당", withinFiveKm[0], withinFiveKm[1]);

        List<RestaurantCandidate> candidates =
                restaurantRepository.findWithinRadius(CENTER_LATITUDE, CENTER_LONGITUDE, 100);

        assertThat(candidates).isEmpty();
    }

    @Autowired
    private RestaurantService restaurantService;

    @Test
    @DisplayName("영업 상태 재확인은 Google 식당 중 미확인·오래된 순으로 자동 제외 식당까지 조회한다")
    void selectsEligibleGoogleRestaurantsInRefreshOrder() {
        jdbcTemplate.update("""
                INSERT INTO restaurants (name, data_provider, google_place_id, latitude, longitude,
                                         external_data_refreshed_at, excluded_at, excluded_reason)
                VALUES ('미확인', 'GOOGLE', 'status-unchecked', 0, 0, NULL, NULL, NULL),
                       ('자동 제외', 'GOOGLE', 'status-auto', 0, 0, '2000-01-01', now(), 'GOOGLE_NOT_FOUND'),
                       ('최근 확인', 'GOOGLE', 'status-recent', 0, 0, '2000-02-01', NULL, NULL),
                       ('수동 제외', 'GOOGLE', 'status-manual', 0, 0, NULL, now(), '신고 확인'),
                       ('운영자 등록', 'CURATED', 'status-curated', 0, 0, NULL, NULL, NULL),
                       ('장소 ID 없음', 'GOOGLE', NULL, 0, 0, NULL, NULL, NULL)
                """);

        List<String> results = restaurantRepository.findGoogleStatusRefreshTargets(DataProvider.GOOGLE,
                List.of(Restaurant.GOOGLE_CLOSED_PERMANENTLY, Restaurant.GOOGLE_NOT_FOUND), Limit.unlimited());

        assertThat(results.stream().filter(id -> id.startsWith("status-")))
                .containsExactly("status-unchecked", "status-auto", "status-recent");
    }

    @Test
    @DisplayName("검색에서 발견한 폐업은 저장하고 영업 재개는 Google 자동 제외만 복구한다")
    void persistsPermanentClosureAndRestoresOnlyAutomaticExclusions() {
        String placeId = "status-lifecycle";
        Restaurant restaurant = restaurantService.upsertFromGoogle(place(placeId, "CLOSED_PERMANENTLY"));
        restaurantRepository.flush();
        assertThat(exclusionReason(placeId)).isEqualTo(Restaurant.GOOGLE_CLOSED_PERMANENTLY);
        assertThat(restaurantRepository.findWithinRadius(0, 0, 20)).isEmpty();

        restaurantService.upsertFromGoogle(place(placeId, null));
        restaurantService.upsertFromGoogle(place(placeId, "CLOSED_TEMPORARILY"));
        restaurantRepository.flush();
        assertThat(exclusionReason(placeId)).isEqualTo(Restaurant.GOOGLE_CLOSED_PERMANENTLY);

        restaurantService.upsertFromGoogle(place(placeId, "OPERATIONAL"));
        restaurantRepository.flush();
        assertThat(exclusionReason(placeId)).isNull();
        assertThat(restaurantRepository.findWithinRadius(0, 0, 20)).hasSize(1);

        jdbcTemplate.update("UPDATE restaurants SET excluded_at = now(), excluded_reason = '신고 확인' WHERE id = ?",
                restaurant.getId());
        entityManager.clear();
        restaurantService.upsertFromGoogle(place(placeId, "CLOSED_PERMANENTLY"));
        restaurantService.upsertFromGoogle(place(placeId, "OPERATIONAL"));
        restaurantRepository.flush();
        assertThat(exclusionReason(placeId)).isEqualTo("신고 확인");
        assertThat(restaurantRepository.findWithinRadius(0, 0, 20)).isEmpty();
    }

    @Test
    @DisplayName("먼저 저장된 갱신이 있어도 후속 Google upsert가 완료되고 변경하지 않은 운영자 제외가 유지된다")
    void upsertsAfterAnotherWriteWithoutOverwritingUnchangedExclusion() {
        String placeId = "status-upsert-race";
        Restaurant restaurant = restaurantService.upsertFromGoogle(place(placeId, "OPERATIONAL"));
        restaurantRepository.flush();

        // 같은 식당을 읽은 뒤 다른 작업이 먼저 기록한 상태를 재현한다.
        jdbcTemplate.update("""
                UPDATE restaurants
                SET external_data_refreshed_at = '2000-01-01', excluded_at = now(), excluded_reason = '신고 확인'
                WHERE id = ?
                """, restaurant.getId());

        restaurantService.upsertFromGoogle(place(placeId, "OPERATIONAL"));
        restaurantRepository.flush();

        assertThat(exclusionReason(placeId)).isEqualTo("신고 확인");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT external_data_refreshed_at > '2000-01-01' FROM restaurants WHERE id = ?",
                Boolean.class, restaurant.getId())).isTrue();
    }

    private String exclusionReason(String placeId) {
        return jdbcTemplate.queryForObject("SELECT excluded_reason FROM restaurants WHERE google_place_id = ?",
                String.class, placeId);
    }

    private GooglePlaceResponse place(String id, String status) {
        return new GooglePlaceResponse(id, new GooglePlaceResponse.DisplayName("테스트 식당", "ko"),
                null, new GooglePlaceResponse.Location(0.0, 0.0), null, null, null, List.of(),
                "korean_restaurant", List.of(), null, null, null, null, null, null, null, null, status);
    }

    private double[] pointAtDistance(double distanceMeters) {
        return jdbcTemplate.queryForObject("""
                SELECT ST_Y(pt::geometry), ST_X(pt::geometry) FROM (
                    SELECT ST_Project(
                        ST_SetSRID(ST_MakePoint(?, ?), 4326)::geography, ?, 0
                    ) AS pt
                ) projected
                """, (rs, rowNum) -> new double[]{rs.getDouble(1), rs.getDouble(2)},
                CENTER_LONGITUDE, CENTER_LATITUDE, distanceMeters);
    }

    private void insertRestaurant(String name, double latitude, double longitude) {
        jdbcTemplate.update("""
                INSERT INTO restaurants (name, food_category, latitude, longitude)
                VALUES (?, 'KOREAN', ?, ?)
                """, name, latitude, longitude);
    }
}
