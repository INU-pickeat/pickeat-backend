package com.pickeat.pickeatbackend.domain.review.dto;

import com.pickeat.pickeatbackend.domain.review.entity.ReviewReportReason;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

// reason: ABUSE(욕설·비방) · SEXUAL(음란·불쾌) · SPAM(광고·도배) · FALSE_INFO(거짓 정보) · PRIVACY(개인정보)
// · PROFILE(작성자 닉네임·프로필 사진) · OTHER. detail은 선택, 최대 300자.
public record ReviewReportRequest(
        @NotNull ReviewReportReason reason,
        @Size(max = 300) String detail
) {
}
