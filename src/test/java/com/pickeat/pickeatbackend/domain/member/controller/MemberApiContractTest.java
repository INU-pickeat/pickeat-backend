package com.pickeat.pickeatbackend.domain.member.controller;

import com.pickeat.pickeatbackend.domain.member.dto.PasswordResetRequest;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.pickeat.pickeatbackend.domain.member.dto.MemberProfileResponse;
import com.pickeat.pickeatbackend.domain.member.dto.UpdateProfileRequest;
import com.pickeat.pickeatbackend.domain.member.service.EmailVerificationService;
import com.pickeat.pickeatbackend.domain.member.service.MemberService;
import com.pickeat.pickeatbackend.global.security.jwt.JwtTokenProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class MemberApiContractTest {

    private static final Long MEMBER_ID = 1L;

    @Autowired MockMvc mockMvc;
    @Autowired JwtTokenProvider jwtTokenProvider;
    @MockitoBean MemberService memberService;
    @MockitoBean EmailVerificationService emailVerificationService;

    private String authorizationHeader;
    private MemberProfileResponse profile;

    @BeforeEach
    void setUp() {
        authorizationHeader = "Bearer " + jwtTokenProvider.createAccessToken(MEMBER_ID);
        profile = new MemberProfileResponse(
                MEMBER_ID, "test@pickeat.com", "픽잇러", "혼밥 전문", "https://cdn.pickeat.com/p.jpg");
    }

    @Test
    @DisplayName("내 프로필 API는 인증이 필요하다")
    void requiresAuthentication() throws Exception {
        mockMvc.perform(get("/api/v1/me"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("내 프로필 조회 API는 프로필 계약을 반환한다")
    void getsMyProfileWithDocumentedContract() throws Exception {
        when(memberService.getProfile(MEMBER_ID)).thenReturn(profile);

        mockMvc.perform(get("/api/v1/me").header("Authorization", authorizationHeader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.memberId").value(MEMBER_ID))
                .andExpect(jsonPath("$.email").value("test@pickeat.com"))
                .andExpect(jsonPath("$.nickname").value("픽잇러"))
                .andExpect(jsonPath("$.bio").value("혼밥 전문"))
                .andExpect(jsonPath("$.profileImageUrl").value("https://cdn.pickeat.com/p.jpg"))
                .andExpect(jsonPath("$.password").doesNotExist());
    }

    @Test
    @DisplayName("내 프로필 수정 API는 수정된 프로필을 반환한다")
    void updatesMyProfileWithDocumentedContract() throws Exception {
        when(memberService.updateProfile(eq(MEMBER_ID), any(UpdateProfileRequest.class))).thenReturn(profile);

        mockMvc.perform(patch("/api/v1/me")
                        .header("Authorization", authorizationHeader)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nickname\":\"픽잇러\",\"bio\":\"혼밥 전문\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nickname").value("픽잇러"));
    }

    @Test
    @DisplayName("닉네임 앞뒤 공백은 검증 전에 제거된다")
    void stripsNicknameBeforeValidation() throws Exception {
        when(memberService.updateProfile(eq(MEMBER_ID), any(UpdateProfileRequest.class))).thenReturn(profile);

        mockMvc.perform(patch("/api/v1/me")
                        .header("Authorization", authorizationHeader)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nickname\":\"  열글자닉네임입니다요  \"}"))
                .andExpect(status().isOk());

        verify(memberService).updateProfile(MEMBER_ID, new UpdateProfileRequest("열글자닉네임입니다요", null, null));
    }

    @Test
    @DisplayName("이메일 인증번호 요청 API는 인증 없이 호출할 수 있다")
    void requestsEmailVerificationWithoutAuthentication() throws Exception {
        mockMvc.perform(post("/api/v1/auth/email-verifications")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\" Test@PickEat.com \"}"))
                .andExpect(status().isNoContent());

        verify(emailVerificationService).sendCode("test@pickeat.com");
    }

    @Test
    @DisplayName("이메일 인증번호 확인 API는 6자리 숫자만 허용한다")
    void rejectsInvalidEmailVerificationCode() throws Exception {
        mockMvc.perform(post("/api/v1/auth/email-verifications/confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"test@pickeat.com\",\"code\":\"12AB\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("GLOBAL_001"));

        verify(emailVerificationService, never()).confirm(any(), any());
    }

    @Test
    @DisplayName("회원가입은 특수문자가 포함된 닉네임을 거부한다")
    void rejectsSpecialCharacterNicknameOnSignUp() throws Exception {
        mockMvc.perform(post("/api/v1/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"test@pickeat.com\",\"password\":\"password123\",\"nickname\":\"픽잇!\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("GLOBAL_001"));

        verify(memberService, never()).signUp(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"nickname\":\"   \"}",
            "{\"nickname\":\"12345678901\"}",
            "{\"nickname\":\"픽잇😀\"}",
            "{\"nickname\":\"픽잇!\"}",
            "{\"nickname\":\"픽 잇\"}",
            "{\"nickname\":\"ㅋㅋ\"}",
            "{\"profileImageUrl\":\"javascript:alert(1)\"}"
    })
    @DisplayName("내 프로필 수정 API는 잘못된 입력을 거부한다")
    void rejectsInvalidProfileUpdate(String body) throws Exception {
        mockMvc.perform(patch("/api/v1/me")
                        .header("Authorization", authorizationHeader)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("GLOBAL_001"));

        verify(memberService, never()).updateProfile(any(), any());
    }

    @Test
    @DisplayName("비밀번호 재설정 API는 인증 없이 호출하고 이메일을 정규화한다")
    void resetsPasswordWithoutAuthentication() throws Exception {
        mockMvc.perform(post("/api/v1/auth/password-reset/email-verifications")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\" Test@PickEat.com \"}"))
                .andExpect(status().isNoContent());
        verify(emailVerificationService).sendPasswordResetCode("test@pickeat.com");

        mockMvc.perform(post("/api/v1/auth/password-reset")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"test@pickeat.com","newPassword":"newpassword1","verificationToken":"test-token"}
                                """))
                .andExpect(status().isNoContent());
        verify(memberService).resetPassword(new PasswordResetRequest("test@pickeat.com", "newpassword1", "test-token"));
    }

    @Test
    @DisplayName("비밀번호 재설정 API는 8자 미만 비밀번호를 거부한다")
    void rejectsShortPasswordOnReset() throws Exception {
        mockMvc.perform(post("/api/v1/auth/password-reset")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"test@pickeat.com\",\"newPassword\":\"short\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("GLOBAL_001"));
        verify(memberService, never()).resetPassword(any());
    }
}
