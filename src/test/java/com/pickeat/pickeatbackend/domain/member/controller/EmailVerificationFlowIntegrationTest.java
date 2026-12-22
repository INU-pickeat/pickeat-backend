package com.pickeat.pickeatbackend.domain.member.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.pickeat.pickeatbackend.domain.member.entity.Member;
import com.pickeat.pickeatbackend.domain.member.repository.MemberRepository;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(properties = "management.health.mail.enabled=false")
@AutoConfigureMockMvc
@Transactional
class EmailVerificationFlowIntegrationTest {

    private static final String AUTH = "/api/v1/auth";
    private static final String PASSWORD = "password123";
    private static final String NEW_PASSWORD = "newpassword1";
    private static final Pattern EMAIL_CODE = Pattern.compile("[0-9]{6}");

    @Autowired MockMvc mockMvc;
    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired MemberRepository memberRepository;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired DataSource dataSource;
    @MockitoBean JavaMailSender mailSender;

    private final String email = "verification-" + UUID.randomUUID() + "@pickeat.com";

    @Test
    @DisplayName("가입용 인증 확인은 200과 토큰·만료 시각을 반환하며 토큰으로 한 번만 가입할 수 있다")
    void signsUpWithTokenAndRejectsReuse() throws Exception {
        String code = sendCode("/email-verifications");
        String token = confirmedToken(code);

        assertInvalidToken(signUp("wrong-token"));
        confirm(code).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("MEMBER_006"));
        signUp(token).andExpect(status().isCreated()).andExpect(jsonPath("$.id").isNumber());
        assertInvalidToken(signUp(token));
    }

    @Test
    @DisplayName("웹 전환 전까지 토큰 없는 요청은 같은 용도로 인증을 마친 경우에만 한 번 허용한다")
    void allowsTokenlessRequestOnlyAfterSamePurposeVerification() throws Exception {
        assertInvalidToken(signUp(null));

        createMember();
        String resetCode = sendCode("/password-reset/email-verifications");
        assertInvalidToken(resetPassword(null));
        confirmedToken(resetCode);
        assertInvalidToken(signUp(null));
        resetPassword(null).andExpect(status().isNoContent());
        assertInvalidToken(resetPassword(null));
        login(NEW_PASSWORD).andExpect(status().isOk());
    }

    @Test
    @DisplayName("재설정용 토큰으로 비밀번호를 한 번만 바꿀 수 있고 기존 refresh token은 모두 폐기된다")
    void resetsPasswordWithTokenAndRevokesRefreshTokens() throws Exception {
        createMember();
        String firstRefreshToken = read(login(PASSWORD).andExpect(status().isOk()), "$.refreshToken");
        String secondRefreshToken = read(login(PASSWORD).andExpect(status().isOk()), "$.refreshToken");
        String token = confirmedToken(sendCode("/password-reset/email-verifications"));

        assertInvalidToken(resetPassword("wrong-token"));
        assertInvalidToken(signUp(token));
        resetPassword(token).andExpect(status().isNoContent());
        assertInvalidToken(resetPassword(token));
        login(PASSWORD).andExpect(status().isUnauthorized());
        login(NEW_PASSWORD).andExpect(status().isOk());
        for (String refreshToken : List.of(firstRefreshToken, secondRefreshToken)) {
            postJson("/refresh", """
                    {"refreshToken":"%s"}
                    """.formatted(refreshToken))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("MEMBER_004"));
        }
    }

    @Test
    @DisplayName("가입용 토큰은 비밀번호 재설정에 사용할 수 없으며 만료된 토큰도 거부한다")
    void rejectsWrongPurposeAndExpiredToken() throws Exception {
        String token = confirmedToken(sendCode("/email-verifications"));
        createMember();

        assertInvalidToken(resetPassword(token));
        jdbcTemplate.update("""
                UPDATE email_verifications SET expires_at = CURRENT_TIMESTAMP - INTERVAL '1 second' WHERE email = ?
                """, email);
        assertInvalidToken(signUp(token));
    }

    @Test
    @DisplayName("배포 전 확인된 행의 이메일은 다시 인증번호를 받아야 한다")
    void rejectsLegacyVerificationWithoutPurposeAndToken() throws Exception {
        jdbcTemplate.update("""
                INSERT INTO email_verifications (email, code_hash, expires_at, verified_at, sent_at)
                VALUES (?, 'legacy-hash', CURRENT_TIMESTAMP + INTERVAL '30 minutes',
                        CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, email);

        assertInvalidToken(confirm("123456"));
        assertInvalidToken(signUp(null));
        assertInvalidToken(signUp("wrong-token"));
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("같은 토큰으로 동시에 비밀번호 재설정을 요청하면 한 건만 성공한다")
    void consumesTokenOnceAcrossConcurrentTransactions() throws Exception {
        try {
            createMember();
            String token = confirmedToken(sendCode("/password-reset/email-verifications"));

            assertThat(runTogether(() -> {
                var response = resetPassword(token).andReturn().getResponse();
                if (response.getStatus() == 403) {
                    assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("MEMBER_005");
                }
                return response.getStatus();
            })).containsExactlyInAnyOrder(204, 403);
        } finally {
            jdbcTemplate.update("DELETE FROM email_verifications WHERE email = ?", email);
            jdbcTemplate.update("DELETE FROM members WHERE email = ?", email);
        }
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("인증번호 실패 횟수는 동시 요청에서도 누락되지 않고 다섯 번에서 멈춘다")
    void enforcesFailedAttemptLimitAcrossConcurrentTransactions() throws Exception {
        try {
            String code = sendCode("/email-verifications");
            String wrongCode = code.equals("000000") ? "000001" : "000000";
            jdbcTemplate.update("UPDATE email_verifications SET failed_attempts = 3 WHERE email = ?", email);

            assertThat(runTogether(() -> confirm(wrongCode).andReturn().getResponse().getStatus()))
                    .containsExactly(400, 400);
            confirm(code).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("MEMBER_006"));
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT failed_attempts FROM email_verifications WHERE email = ?", Integer.class, email))
                    .isEqualTo(5);
        } finally {
            jdbcTemplate.update("DELETE FROM email_verifications WHERE email = ?", email);
        }
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("메일 서버 응답을 기다리는 동안 DB 커넥션을 잡지 않고, 발송에 실패하면 바로 다시 보낼 수 있다")
    void releasesConnectionWhileSendingAndAllowsImmediateRetryAfterFailure() throws Exception {
        HikariDataSource pool = dataSource.unwrap(HikariDataSource.class);
        AtomicInteger activeDuringSend = new AtomicInteger(-1);
        doAnswer(invocation -> {
            activeDuringSend.set(pool.getHikariPoolMXBean().getActiveConnections());
            throw new MailSendException("timeout");
        }).doNothing().when(mailSender).send(any(SimpleMailMessage.class));
        String body = """
                {"email":"%s"}
                """.formatted(email);
        try {
            postJson("/email-verifications", body)
                    .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("MEMBER_009"));
            assertThat(activeDuringSend).hasValue(0);

            postJson("/email-verifications", body).andExpect(status().isNoContent());
            postJson("/email-verifications", body)
                    .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("MEMBER_008"));
        } finally {
            jdbcTemplate.update("DELETE FROM email_verifications WHERE email = ?", email);
        }
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("처음 요청하는 이메일로 동시에 요청해도 메일은 한 통만 나가고 나머지는 재발송 제한에 걸린다")
    void sendsOneMailAcrossConcurrentFirstRequests() throws Exception {
        try {
            assertThat(runTogether(() -> postJson("/email-verifications", """
                    {"email":"%s"}
                    """.formatted(email)).andReturn().getResponse().getStatus()))
                    .containsExactlyInAnyOrder(204, 429);
            verify(mailSender, times(1)).send(any(SimpleMailMessage.class));
        } finally {
            jdbcTemplate.update("DELETE FROM email_verifications WHERE email = ?", email);
        }
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("메일은 도착했지만 발송 오류로 끝난 사이에 확인을 마친 인증은 지우지 않는다")
    void keepsVerificationConfirmedBeforeDeliveryErrorReturns() throws Exception {
        AtomicReference<String> token = new AtomicReference<>();
        doAnswer(invocation -> {
            var code = EMAIL_CODE.matcher(invocation.<SimpleMailMessage>getArgument(0).getText());
            assertThat(code.find()).isTrue();
            token.set(confirmedToken(code.group()));
            throw new MailSendException("response lost");
        }).when(mailSender).send(any(SimpleMailMessage.class));
        try {
            postJson("/email-verifications", """
                    {"email":"%s"}
                    """.formatted(email)).andExpect(status().isServiceUnavailable());

            signUp(token.get()).andExpect(status().isCreated());
        } finally {
            jdbcTemplate.update("DELETE FROM email_verifications WHERE email = ?", email);
            jdbcTemplate.update("DELETE FROM members WHERE email = ?", email);
        }
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("재발송을 동시에 요청하면 메일은 한 통만 나가고 나머지는 재발송 제한에 걸린다")
    void sendsOneMailAcrossConcurrentResends() throws Exception {
        try {
            sendCode("/email-verifications");
            jdbcTemplate.update("""
                    UPDATE email_verifications SET sent_at = CURRENT_TIMESTAMP - INTERVAL '2 minutes' WHERE email = ?
                    """, email);

            assertThat(runTogether(() -> postJson("/email-verifications", """
                    {"email":"%s"}
                    """.formatted(email)).andReturn().getResponse().getStatus()))
                    .containsExactlyInAnyOrder(204, 429);
            verify(mailSender, times(2)).send(any(SimpleMailMessage.class));
        } finally {
            jdbcTemplate.update("DELETE FROM email_verifications WHERE email = ?", email);
        }
    }

    private void createMember() {
        memberRepository.saveAndFlush(Member.builder()
                .email(email)
                .password(passwordEncoder.encode(PASSWORD))
                .nickname("이메일테스트")
                .build());
    }

    private String sendCode(String path) throws Exception {
        postJson(path, """
                {"email":"%s"}
                """.formatted(email)).andExpect(status().isNoContent());

        ArgumentCaptor<SimpleMailMessage> mail = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(mail.capture());
        var code = EMAIL_CODE.matcher(mail.getValue().getText());
        assertThat(code.find()).isTrue();
        return code.group();
    }

    private String confirmedToken(String code) throws Exception {
        Instant beforeConfirm = Instant.now();
        ResultActions response = confirm(code).andExpect(status().isOk())
                .andExpect(jsonPath("$.verificationToken").isString())
                .andExpect(jsonPath("$.expiresAt").isString());
        assertThat(Instant.parse(read(response, "$.expiresAt")))
                .isBetween(beforeConfirm.plusSeconds(1800), Instant.now().plusSeconds(1800));
        String token = read(response, "$.verificationToken");
        assertThat(token).matches("[A-Za-z0-9_-]{43}");
        return token;
    }

    private ResultActions confirm(String code) throws Exception {
        return postJson("/email-verifications/confirm", """
                {"email":"%s","code":"%s"}
                """.formatted(email, code));
    }

    private ResultActions signUp(String token) throws Exception {
        return postJson("/signup", """
                {"email":"%s","password":"%s","nickname":"이메일테스트"%s}
                """.formatted(email, PASSWORD, tokenField(token)));
    }

    private ResultActions resetPassword(String token) throws Exception {
        return postJson("/password-reset", """
                {"email":"%s","newPassword":"%s"%s}
                """.formatted(email, NEW_PASSWORD, tokenField(token)));
    }

    private ResultActions login(String password) throws Exception {
        return postJson("/login", """
                {"email":"%s","password":"%s"}
                """.formatted(email, password));
    }

    private ResultActions postJson(String path, String body) throws Exception {
        return mockMvc.perform(post(AUTH + path).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static String tokenField(String token) {
        return token == null ? "" : ",\"verificationToken\":\"%s\"".formatted(token);
    }

    private static void assertInvalidToken(ResultActions response) throws Exception {
        response.andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("MEMBER_005"));
    }

    private static String read(ResultActions result, String path) throws Exception {
        return JsonPath.read(result.andReturn().getResponse().getContentAsString(), path);
    }

    private static List<Integer> runTogether(Callable<Integer> request) throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            Callable<Integer> synchronizedRequest = () -> {
                start.await(5, TimeUnit.SECONDS);
                return request.call();
            };
            var first = executor.submit(synchronizedRequest);
            var second = executor.submit(synchronizedRequest);
            return List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
        }
    }
}
