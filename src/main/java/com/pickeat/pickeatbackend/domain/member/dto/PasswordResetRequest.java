package com.pickeat.pickeatbackend.domain.member.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Locale;

public record PasswordResetRequest(
        @NotBlank @Email String email,
        @NotBlank @Size(min = 8, max = 64) String newPassword,
        @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED, description = "인증번호 확인 응답의 토큰. 웹 전환 전까지 선택") String verificationToken
) {

    public PasswordResetRequest {
        email = email == null ? null : email.strip().toLowerCase(Locale.ROOT);
    }
}
