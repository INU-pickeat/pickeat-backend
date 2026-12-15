package com.pickeat.pickeatbackend.domain.member.dto;

import java.time.Instant;

public record EmailVerificationConfirmResponse(String verificationToken, Instant expiresAt) {
}
