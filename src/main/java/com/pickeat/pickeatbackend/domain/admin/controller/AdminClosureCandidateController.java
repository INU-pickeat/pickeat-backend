package com.pickeat.pickeatbackend.domain.admin.controller;

import com.pickeat.pickeatbackend.domain.restaurant.dto.ClosureCandidateResponse;
import com.pickeat.pickeatbackend.domain.restaurant.dto.ClosureCandidateReviewRequest;
import com.pickeat.pickeatbackend.domain.restaurant.service.ClosureCandidateService;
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
public class AdminClosureCandidateController {

    private final ClosureCandidateService closureCandidateService;

    /** 인허가 데이터에서 폐업으로 나왔고 아직 확인하지 않은 식당. 최근 폐업부터. */
    @GetMapping("/api/admin/closure-candidates")
    public List<ClosureCandidateResponse> pending() {
        return closureCandidateService.pending();
    }

    // consumes를 JSON으로 묶어 다른 사이트의 폼 전송(CSRF)을 막는다.
    @PostMapping(value = "/api/admin/closure-candidates/{candidateId}/review", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> review(
            @PathVariable Long candidateId,
            @Valid @RequestBody ClosureCandidateReviewRequest request
    ) {
        closureCandidateService.review(candidateId, request.closed());
        return ResponseEntity.noContent().build();
    }
}
