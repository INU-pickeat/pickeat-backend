package com.pickeat.pickeatbackend.domain.member.dto;

import java.time.Instant;

public record BlockedMemberResponse(Long memberId, String nickname, String profileImageUrl, Instant blockedAt) {
}
