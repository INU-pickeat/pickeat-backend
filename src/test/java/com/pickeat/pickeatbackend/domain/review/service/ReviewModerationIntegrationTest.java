package com.pickeat.pickeatbackend.domain.review.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.pickeat.pickeatbackend.global.security.jwt.JwtTokenProvider;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ReviewModerationIntegrationTest {

    @Autowired MockMvc mockMvc;
    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired EntityManager entityManager;
    @Autowired JwtTokenProvider jwtTokenProvider;
    @Value("${admin.username}") String adminUsername;
    @Value("${admin.password}") String adminPassword;

    private Long viewer;
    private Long author;
    private Long other;
    private Long restaurant;
    private Long otherReview;
    private Long authorReview;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("UPDATE reviews SET visibility = 'PRIVATE'");
        viewer = insertMember("viewer");
        author = insertMember("author");
        other = insertMember("other");
        restaurant = insert("INSERT INTO restaurants (name, latitude, longitude) VALUES ('신고 식당', 37.5, 127.0) RETURNING id");
        otherReview = insertReview(other, "먼저 쓴 후기");
        authorReview = insertReview(author, "나중에 쓴 후기");
    }

    @Test
    @DisplayName("신고하면 신고한 사람에게만 후기가 사라지고, 중복·본인 신고는 거부한다")
    void reportHidesReviewFromReporterOnly() throws Exception {
        report(viewer, authorReview).andExpect(status().isCreated());

        expectFeed(viewer, otherReview);
        expectFeed(other, authorReview, otherReview);
        summary(viewer).andExpect(jsonPath("$.oneLineReview").value("먼저 쓴 후기"))
                .andExpect(jsonPath("$.oneLineReviewId").value(otherReview));
        summary(null).andExpect(jsonPath("$.oneLineReviewId").value(authorReview));
        report(viewer, authorReview).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REVIEW_010"));
        report(author, authorReview).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("REVIEW_011"));
    }

    @Test
    @DisplayName("남의 비공개 후기는 신고할 수 없고 존재도 알리지 않는다")
    void cannotReportPrivateReview() throws Exception {
        jdbcTemplate.update("UPDATE reviews SET visibility = 'PRIVATE' WHERE id = ?", authorReview);

        report(viewer, authorReview).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("REVIEW_001"));
    }

    @Test
    @DisplayName("차단하면 차단한 사람에게만 상대의 후기·한줄평·좋아요 알림이 사라지고, 풀면 돌아온다")
    void blockHidesAuthorFromBlockerOnly() throws Exception {
        Long myReview = insertReview(viewer, "내 후기");
        jdbcTemplate.update("INSERT INTO review_likes (review_id, member_id) VALUES (?, ?)", myReview, author);
        String block = "/api/v1/members/" + author + "/block";

        call(viewer, HttpMethod.POST, block, null).andExpect(status().isNoContent());
        call(viewer, HttpMethod.POST, block, null).andExpect(status().isNoContent());

        expectFeed(viewer, myReview, otherReview);
        expectFeed(author, myReview, authorReview, otherReview);
        call(viewer, HttpMethod.GET, "/api/v1/me/notifications", null)
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("author"))));
        call(viewer, HttpMethod.GET, "/api/v1/me/blocks", null)
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].memberId").value(author))
                .andExpect(jsonPath("$[0].nickname").value("author"));
        jdbcTemplate.update("DELETE FROM reviews WHERE id = ?", myReview);
        call(viewer, HttpMethod.GET, "/api/v1/restaurants/" + restaurant, null)
                .andExpect(jsonPath("$.oneLineReview").value("먼저 쓴 후기"))
                .andExpect(jsonPath("$.oneLineReviewId").value(otherReview));

        call(viewer, HttpMethod.DELETE, block, null).andExpect(status().isNoContent());
        expectFeed(viewer, authorReview, otherReview);
    }

    @Test
    @DisplayName("자기 자신이나 없는 회원은 차단할 수 없다")
    void rejectsInvalidBlockTarget() throws Exception {
        call(viewer, HttpMethod.POST, "/api/v1/members/" + viewer + "/block", null)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("MEMBER_011"));
        call(viewer, HttpMethod.POST, "/api/v1/members/999999999/block", null)
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("MEMBER_003"));
    }

    @Test
    @DisplayName("관리자가 숨기면 작성자 본인만 볼 수 있고, 다시 보이게 할 수 있다")
    void adminHidesAndRestoresReview() throws Exception {
        report(viewer, authorReview);
        reported().andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].reviewId").value(authorReview))
                .andExpect(jsonPath("$[0].pendingCount").value(1))
                .andExpect(jsonPath("$[0].reports[0]").value("ABUSE: 욕설이 있어요"))
                .andExpect(jsonPath("$[0].imageUrls[0]").value("https://x/a.jpg"));

        moderate(authorReview, "HIDE").andExpect(status().isNoContent());
        entityManager.clear();

        expectFeed(other, otherReview);
        summary(null).andExpect(jsonPath("$.reviewCount").value(1)).andExpect(jsonPath("$.oneLineReviewId").value(otherReview));
        String path = "/api/v1/reviews/" + authorReview;
        call(other, HttpMethod.GET, path, null).andExpect(status().isNotFound());
        call(other, HttpMethod.POST, path + "/likes", null).andExpect(status().isNotFound());
        // 작성자가 고치거나 다시 공개해도 숨김은 풀리지 않는다.
        call(author, HttpMethod.PATCH, path, "{\"content\":\"고친 후기\",\"visibility\":\"PUBLIC\"}").andExpect(status().isOk());
        entityManager.flush();
        entityManager.clear();
        expectFeed(other, otherReview);
        reported().andExpect(jsonPath("$[0].pendingCount").value(0)).andExpect(jsonPath("$[0].hiddenAt").isNotEmpty());
        assertThat(reportStatus()).isEqualTo("ACCEPTED");

        // 다른 창에 남아 있던 "문제 없음"으로는 숨김이 풀리지 않는다.
        moderate(authorReview, "DISMISS").andExpect(status().isNoContent());
        entityManager.clear();
        expectFeed(other, otherReview);

        moderate(authorReview, "RESTORE").andExpect(status().isNoContent());
        entityManager.clear();
        expectFeed(other, authorReview, otherReview);
        reported().andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    @DisplayName("문제 없음으로 처리하면 후기는 그대로 보이고 신고 목록에서 빠진다")
    void adminDismissesReport() throws Exception {
        report(viewer, authorReview);

        moderate(authorReview, "DISMISS").andExpect(status().isNoContent());

        assertThat(reportStatus()).isEqualTo("REJECTED");
        reported().andExpect(jsonPath("$.length()").value(0));
        expectFeed(other, authorReview, otherReview);
    }

    @Test
    @DisplayName("신고 처리는 관리자 계정으로만 할 수 있다")
    void moderationRequiresAdmin() throws Exception {
        call(viewer, HttpMethod.POST, "/api/admin/reviews/" + authorReview + "/moderation", "{\"action\":\"HIDE\"}")
                .andExpect(status().isUnauthorized());
        call(viewer, HttpMethod.GET, "/api/admin/reported-reviews", null).andExpect(status().isUnauthorized());
        moderate(999999999L, "HIDE").andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("좋아요를 누른 뒤 비공개로 바뀐 후기도 좋아요를 취소할 수 있다")
    void unlikesReviewThatBecamePrivate() throws Exception {
        jdbcTemplate.update("INSERT INTO review_likes (review_id, member_id) VALUES (?, ?)", authorReview, viewer);
        jdbcTemplate.update("UPDATE reviews SET visibility = 'PRIVATE' WHERE id = ?", authorReview);
        String path = "/api/v1/reviews/" + authorReview + "/likes";

        call(viewer, HttpMethod.DELETE, path, null).andExpect(status().isOk()).andExpect(jsonPath("$.liked").value(false));
        // 누른 적이 없는 사람에게는 비공개 후기의 존재를 알리지 않는다.
        call(other, HttpMethod.DELETE, path, null).andExpect(status().isNotFound());
    }

    private void expectFeed(Long memberId, Long... reviewIds) throws Exception {
        ResultActions feed = call(memberId, HttpMethod.GET, "/api/v1/feed", null)
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(reviewIds.length));
        for (int i = 0; i < reviewIds.length; i++) {
            feed.andExpect(jsonPath("$.items[" + i + "].reviewId").value(reviewIds[i]));
        }
    }

    private ResultActions summary(Long memberId) throws Exception {
        return call(memberId, HttpMethod.GET, "/api/v1/restaurants/" + restaurant + "/review-summary", null)
                .andExpect(status().isOk());
    }

    private ResultActions report(Long memberId, Long reviewId) throws Exception {
        return call(memberId, HttpMethod.POST, "/api/v1/reviews/" + reviewId + "/reports",
                "{\"reason\":\"ABUSE\",\"detail\":\" 욕설이 있어요 \"}");
    }

    private ResultActions reported() throws Exception {
        return mockMvc.perform(get("/api/admin/reported-reviews").with(httpBasic(adminUsername, adminPassword)))
                .andExpect(status().isOk());
    }

    private ResultActions moderate(Long reviewId, String action) throws Exception {
        return mockMvc.perform(request(HttpMethod.POST, "/api/admin/reviews/{id}/moderation", reviewId)
                .with(httpBasic(adminUsername, adminPassword))
                .contentType(MediaType.APPLICATION_JSON).content("{\"action\":\"" + action + "\"}"));
    }

    private ResultActions call(Long memberId, HttpMethod method, String path, String body) throws Exception {
        var builder = request(method, path);
        if (memberId != null) {
            builder.header("Authorization", "Bearer " + jwtTokenProvider.createAccessToken(memberId));
        }
        if (body != null) {
            builder.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mockMvc.perform(builder);
    }

    private String reportStatus() {
        return jdbcTemplate.queryForObject("SELECT status FROM review_reports WHERE review_id = ?", String.class, authorReview);
    }

    private Long insertMember(String nickname) {
        return insert("INSERT INTO members (email, password, nickname, created_at, updated_at) "
                + "VALUES (?, 'x', ?, now(), now()) RETURNING id", nickname + "@moderation.example.com", nickname);
    }

    private Long insertReview(Long memberId, String text) {
        Long session = insert("INSERT INTO recommendation_sessions (member_id, companion_type, latitude, longitude) "
                + "VALUES (?, 'SOLO', 37.5, 127.0) RETURNING id", memberId);
        Long pick = insert("INSERT INTO picks (member_id, restaurant_id, recommendation_session_id, companion_type, status) "
                + "VALUES (?, ?, ?, 'SOLO', 'REVIEWED') RETURNING id", memberId, restaurant, session);
        Long review = insert("INSERT INTO reviews (pick_id, member_id, restaurant_id, content, food_category, companion_type) "
                + "VALUES (?, ?, ?, ?, 'KOREAN', 'SOLO') RETURNING id", pick, memberId, restaurant, text);
        jdbcTemplate.update("INSERT INTO review_images (review_id, image_url, display_order) VALUES (?, 'https://x/a.jpg', 0)", review);
        return review;
    }

    private Long insert(String sql, Object... args) {
        return jdbcTemplate.queryForObject(sql, Long.class, args);
    }
}
