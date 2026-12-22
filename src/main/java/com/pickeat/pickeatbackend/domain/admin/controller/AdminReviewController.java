package com.pickeat.pickeatbackend.domain.admin.controller;

import com.pickeat.pickeatbackend.domain.review.dto.ReportedReviewResponse;
import com.pickeat.pickeatbackend.domain.review.dto.ReviewModerationRequest;
import com.pickeat.pickeatbackend.domain.review.service.ReviewModerationService;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

// 관리자 HTTP Basic 인증은 SecurityConfig.adminFilterChain에서 건다.
@RestController
@RequiredArgsConstructor
public class AdminReviewController {

    private final ReviewModerationService reviewModerationService;

    /** 처리할 신고가 있는 후기와 숨긴 후기. 신고가 많은 순. */
    @GetMapping("/api/admin/reported-reviews")
    public List<ReportedReviewResponse> reported() {
        return reviewModerationService.reported();
    }

    // consumes를 JSON으로 묶어 다른 사이트의 폼 전송(CSRF)을 막는다.
    @PostMapping(value = "/api/admin/reviews/{reviewId}/moderation", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> moderate(
            @PathVariable Long reviewId,
            @Valid @RequestBody ReviewModerationRequest request
    ) {
        reviewModerationService.moderate(reviewId, request.action());
        return ResponseEntity.noContent().build();
    }
}
