package com.pickeat.pickeatbackend.domain.review.dto;

import java.time.Instant;
import java.util.List;

/** 관리자 "신고된 후기" 한 줄. pendingCount가 0이면 처리가 끝나 숨겨 둔 후기다. */
public record ReportedReviewResponse(
        Long reviewId,
        String restaurantName,
        Long authorId,
        String authorNickname,
        String authorProfileImageUrl,
        String content,
        List<String> imageUrls,
        long pendingCount,
        // "사유: 설명" 형식. 오래된 신고부터.
        List<String> reports,
        Instant hiddenAt
) {
}
