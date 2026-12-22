package com.pickeat.pickeatbackend.domain.restaurant.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.pickeat.pickeatbackend.domain.restaurant.client.FoodLicence;
import com.pickeat.pickeatbackend.domain.restaurant.client.FoodLicenceClient;
import com.pickeat.pickeatbackend.domain.restaurant.dto.ClosureCandidateResponse;
import com.pickeat.pickeatbackend.domain.restaurant.entity.Restaurant;
import com.pickeat.pickeatbackend.domain.restaurant.repository.RestaurantRepository;
import jakarta.persistence.EntityManager;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

// 인허가 점검 → 의심 목록 → 관리자 판정을 실제 DB로 확인한다. 인허가 API만 가짜로 바꾼다.
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class LicenceClosureCheckIntegrationTest {

    private static final String MAPO = "3130000";
    private static final String ROAD = "테스트로 7";
    private static final FoodLicence CLOSED = licence("L-1", "화설", "03", "2026-12-16", "서울특별시 마포구 테스트로 7, 1층");

    @Autowired RestaurantRepository restaurantRepository;
    @Autowired ClosureCandidateService closureCandidateService;
    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired EntityManager entityManager;
    @Autowired MockMvc mockMvc;
    @MockitoBean FoodLicenceClient foodLicenceClient;

    private Long restaurantId;

    @BeforeEach
    void setUp() {
        // 로컬 DB에 있던 서울 식당은 점검 대상에서 뺀다(테스트 트랜잭션이라 롤백된다).
        jdbcTemplate.update("UPDATE restaurants SET excluded_at = now() WHERE excluded_at IS NULL");
        restaurantId = jdbcTemplate.queryForObject("""
                INSERT INTO restaurants (name, food_category, latitude, longitude, address, google_place_id)
                VALUES ('화설 | Hwaseol', 'KOREAN', 37.5, 126.9, '대한민국 서울특별시 마포구 테스트로 7', 'licence-test')
                RETURNING id
                """, Long.class);
    }

    @Test
    @DisplayName("같은 주소·이름의 인허가가 모두 폐업이면 다른 곳에서 영업 중인 주소와 함께 의심 목록에 올린다")
    void recordsSuspicionWithOpenElsewhere() {
        FoodLicence other = licence("L-9", "다른식당", "01", "", "서울특별시 마포구 테스트로 7, 2층");
        FoodLicence moved = licence("L-2", "화설", "01", "", "서울특별시 마포구 새길 3");
        found(List.of(CLOSED, other), List.of(CLOSED, moved));

        check();
        check();

        List<ClosureCandidateResponse> pending = closureCandidateService.pending();
        assertThat(pending).hasSize(1);
        assertThat(pending.getFirst().restaurantId()).isEqualTo(restaurantId);
        assertThat(pending.getFirst().closedOn()).isEqualTo(LocalDate.of(2026, 12, 16));
        assertThat(pending.getFirst().openElsewhereAddress()).isEqualTo("서울특별시 마포구 새길 3");
        assertThat(restaurant().getExcludedAt()).as("운영자 확인 전에는 추천에서 빼지 않는다").isNull();
    }

    @Test
    @DisplayName("같은 자리에 영업 중인 인허가가 하나라도 있으면 지난 의심을 지운다")
    void clearsSuspicionWhenOpenLicenceExists() {
        found(List.of(CLOSED), List.of());
        check();
        found(List.of(CLOSED, licence("L-3", "화설", "01", "", CLOSED.roadAddress())), List.of());
        check();

        assertThat(closureCandidateService.pending()).isEmpty();
    }

    @Test
    @DisplayName("인허가 조회가 실패하면 지난 의심을 그대로 둔다")
    void keepsSuspicionOnFailure() {
        found(List.of(CLOSED), List.of());
        check();
        reset(foodLicenceClient);
        when(foodLicenceClient.findByRoadAddress(any(), any())).thenThrow(new IllegalStateException("limit"));
        check();

        assertThat(closureCandidateService.pending()).hasSize(1);
    }

    @Test
    @DisplayName("폐업 확인을 누르면 추천에서 빠지고 목록에서 사라지며 두 번째 판정은 404다")
    void excludesRestaurantOnConfirm() throws Exception {
        found(List.of(CLOSED), List.of());
        check();
        Long id = closureCandidateService.pending().getFirst().id();

        review(id, "{\"closed\":true}").andExpect(status().isNoContent());
        entityManager.flush();
        entityManager.clear();

        assertThat(restaurant().getExcludedAt()).isNotNull();
        assertThat(restaurant().getExcludedReason()).startsWith("폐업 확인 (").endsWith("인허가 대조)");
        assertThat(closureCandidateService.pending()).isEmpty();
        review(id, "{\"closed\":false}").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESTAURANT_004"));
    }

    @Test
    @DisplayName("폐업 확인한 식당의 제외가 풀렸으면 다음 점검에서 다시 의심 목록에 올린다")
    void revivesAcceptedLicenceWhenExclusionIsLost() throws Exception {
        found(List.of(CLOSED), List.of());
        check();
        review(closureCandidateService.pending().getFirst().id(), "{\"closed\":true}").andExpect(status().isNoContent());
        entityManager.flush();
        entityManager.clear();
        jdbcTemplate.update("UPDATE restaurants SET excluded_at = NULL, excluded_reason = NULL WHERE id = ?", restaurantId);
        check();

        assertThat(closureCandidateService.pending()).hasSize(1);
    }

    @Test
    @DisplayName("영업 중으로 판정한 인허가는 다음 점검에서 다시 올라오지 않는다")
    void doesNotReviveRejectedLicence() throws Exception {
        found(List.of(CLOSED), List.of());
        check();
        review(closureCandidateService.pending().getFirst().id(), "{\"closed\":false}").andExpect(status().isNoContent());
        entityManager.flush();
        check();

        assertThat(closureCandidateService.pending()).isEmpty();
        assertThat(restaurant().getExcludedAt()).isNull();
    }

    @Test
    @DisplayName("관리자 인증이 없거나 JSON이 아니거나 판정 값이 없으면 거부한다")
    void rejectsUnsafeReviewRequests() throws Exception {
        found(List.of(CLOSED), List.of());
        check();
        String path = "/api/admin/closure-candidates";
        Long id = closureCandidateService.pending().getFirst().id();

        mockMvc.perform(get(path)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(path).with(httpBasic("admin", "admin123"))).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].licenceName").value("화설"));
        mockMvc.perform(post(path + "/" + id + "/review").contentType(MediaType.APPLICATION_JSON)
                .content("{\"closed\":true}")).andExpect(status().isUnauthorized());
        // 다른 사이트의 폼이 보낼 수 있는 형식
        mockMvc.perform(post(path + "/" + id + "/review").with(httpBasic("admin", "admin123"))
                .contentType(MediaType.TEXT_PLAIN).content("{\"closed\":true}"))
                .andExpect(status().isBadRequest());
        review(id, "{}").andExpect(status().isBadRequest());

        assertThat(closureCandidateService.pending()).hasSize(1);
    }

    private ResultActions review(Long id, String body) throws Exception {
        return mockMvc.perform(post("/api/admin/closure-candidates/" + id + "/review")
                .with(httpBasic("admin", "admin123")).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private void found(List<FoodLicence> atAddress, List<FoodLicence> byName) {
        when(foodLicenceClient.findByRoadAddress(MAPO, ROAD)).thenReturn(atAddress);
        when(foodLicenceClient.findByName(eq(MAPO), eq("화설"))).thenReturn(byName);
    }

    private void check() {
        new LicenceClosureCheckJob(restaurantRepository, foodLicenceClient, closureCandidateService)
                .check((int) (restaurantId % 7));
    }

    private Restaurant restaurant() {
        return restaurantRepository.findById(restaurantId).orElseThrow();
    }

    private static FoodLicence licence(String no, String name, String status, String closedOn, String roadAddress) {
        return new FoodLicence(no, name, roadAddress, null, status, closedOn);
    }
}
