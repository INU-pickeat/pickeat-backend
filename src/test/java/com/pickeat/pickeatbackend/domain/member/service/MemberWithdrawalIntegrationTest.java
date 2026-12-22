package com.pickeat.pickeatbackend.domain.member.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.pickeat.pickeatbackend.domain.review.storage.ReviewImageStorage;
import com.pickeat.pickeatbackend.global.security.jwt.JwtTokenProvider;
import jakarta.persistence.EntityManager;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class MemberWithdrawalIntegrationTest {

    @Autowired MockMvc mockMvc;
    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired EntityManager entityManager;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired JwtTokenProvider jwtTokenProvider;
    @MockitoBean ReviewImageStorage imageStorage;

    private Long leaving;
    private Long staying;
    private Long stayingReview;

    @BeforeEach
    void setUp() {
        leaving = insertMember("leaving@example.com");
        staying = insertMember("staying@example.com");
        Long restaurant = insert("INSERT INTO restaurants (name, latitude, longitude) VALUES ('탈퇴 식당', 37.5, 127.0) RETURNING id");
        Long leavingReview = insertReview(leaving, restaurant);
        stayingReview = insertReview(staying, restaurant);
        jdbcTemplate.update("INSERT INTO review_likes (review_id, member_id) VALUES (?, ?), (?, ?)",
                leavingReview, staying, stayingReview, leaving);
        jdbcTemplate.update("INSERT INTO refresh_tokens (member_id, token_hash, expires_at) VALUES (?, 'withdraw-hash', now())", leaving);
        jdbcTemplate.update("INSERT INTO restaurant_reports (restaurant_id, member_id, reason) VALUES (?, ?, 'CLOSED')",
                restaurant, leaving);
        jdbcTemplate.update("INSERT INTO email_verifications (email, code_hash, expires_at, sent_at) "
                + "VALUES ('leaving@example.com', 'hash', now(), now())");
    }

    @Test
    @DisplayName("탈퇴하면 회원과 연결된 행이 모두 사라지고 다른 회원의 데이터는 남는다")
    void deletesEverythingOfMemberOnly() throws Exception {
        withdraw("password123").andExpect(status().isNoContent());
        entityManager.clear();

        // 회원을 참조하는 테이블이 새로 생기면 여기서 빠뜨린 것을 알 수 있도록 DB의 외래 키를 따라 확인한다.
        List<String> tables = jdbcTemplate.queryForList("""
                SELECT conrelid::regclass::text FROM pg_constraint
                WHERE contype = 'f' AND confrelid = 'members'::regclass
                """, String.class);
        assertThat(tables).contains("picks", "reviews", "review_likes", "recommendation_sessions");
        for (String table : tables) {
            assertThat(count("SELECT count(*) FROM " + table + " WHERE member_id = ?", leaving)).as(table).isZero();
        }
        assertThat(count("SELECT count(*) FROM members WHERE id = ?", leaving)).isZero();
        assertThat(count("SELECT count(*) FROM email_verifications WHERE email = ?", "leaving@example.com")).isZero();
        assertThat(count("SELECT count(*) FROM reviews WHERE id = ?", stayingReview)).isOne();
        assertThat(count("SELECT count(*) FROM picks WHERE member_id = ?", staying)).isOne();
        verify(imageStorage).deleteAll(leaving);

        // 남아 있는 access token으로 다시 불러도 새로 만들어지는 것은 없다.
        withdraw("password123").andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("비밀번호가 틀리면 403 MEMBER_010으로 거부하고 아무것도 지우지 않는다")
    void rejectsWrongPassword() throws Exception {
        withdraw("wrong-password").andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("MEMBER_010"));

        assertThat(count("SELECT count(*) FROM reviews WHERE member_id = ?", leaving)).isOne();
        verify(imageStorage, never()).deleteAll(leaving);
    }

    @Test
    @DisplayName("사진 삭제가 실패해도 탈퇴는 완료된다")
    void completesEvenIfImageDeletionFails() throws Exception {
        doThrow(new IllegalStateException("s3")).when(imageStorage).deleteAll(leaving);

        withdraw("password123").andExpect(status().isNoContent());

        assertThat(count("SELECT count(*) FROM members WHERE id = ?", leaving)).isZero();
    }

    @Test
    @DisplayName("로그인하지 않으면 탈퇴할 수 없다")
    void requiresLogin() throws Exception {
        mockMvc.perform(delete("/api/v1/me").contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"password123\"}"))
                .andExpect(status().isUnauthorized());
    }

    private ResultActions withdraw(String password) throws Exception {
        return mockMvc.perform(delete("/api/v1/me")
                .header("Authorization", "Bearer " + jwtTokenProvider.createAccessToken(leaving))
                .contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"" + password + "\"}"));
    }

    private Long insertMember(String email) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO members (email, password, nickname, created_at, updated_at)
                VALUES (?, ?, '탈퇴', now(), now()) RETURNING id
                """, Long.class, email, passwordEncoder.encode("password123"));
    }

    private Long insertReview(Long memberId, Long restaurantId) {
        Long session = insert("INSERT INTO recommendation_sessions (member_id, companion_type, latitude, longitude) "
                + "VALUES (?, 'SOLO', 37.5, 127.0) RETURNING id", memberId);
        Long pick = insert("INSERT INTO picks (member_id, restaurant_id, recommendation_session_id, companion_type, status) "
                + "VALUES (?, ?, ?, 'SOLO', 'REVIEWED') RETURNING id", memberId, restaurantId, session);
        Long review = insert("INSERT INTO reviews (pick_id, member_id, restaurant_id, content, food_category, companion_type) "
                + "VALUES (?, ?, ?, '맛있어요', 'KOREAN', 'SOLO') RETURNING id", pick, memberId, restaurantId);
        jdbcTemplate.update("INSERT INTO review_images (review_id, image_url, display_order) VALUES (?, 'https://x/a.jpg', 0)", review);
        return review;
    }

    private Long insert(String sql, Object... args) {
        return jdbcTemplate.queryForObject(sql, Long.class, args);
    }

    private int count(String sql, Object arg) {
        return jdbcTemplate.queryForObject(sql, Integer.class, arg);
    }
}
