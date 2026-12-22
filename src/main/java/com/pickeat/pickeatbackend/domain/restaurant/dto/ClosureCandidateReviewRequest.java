package com.pickeat.pickeatbackend.domain.restaurant.dto;

import jakarta.validation.constraints.NotNull;

/** closed가 true면 추천에서 빼고, false면 영업 중으로 보고 목록에서만 지운다. */
public record ClosureCandidateReviewRequest(@NotNull Boolean closed) {
}
