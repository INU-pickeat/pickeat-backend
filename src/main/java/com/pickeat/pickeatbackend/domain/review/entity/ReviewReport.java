package com.pickeat.pickeatbackend.domain.review.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

// 처리 상태(status)는 DB 기본값 PENDING으로 시작하고 ReviewModerationService가 SQL로만 바꾼다.
@Entity
@Table(name = "review_reports")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ReviewReport {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, updatable = false)
    private Long reviewId;

    @Column(nullable = false, updatable = false)
    private Long memberId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 30)
    private ReviewReportReason reason;

    @Column(length = 300, updatable = false)
    private String detail;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    public ReviewReport(Long reviewId, Long memberId, ReviewReportReason reason, String detail) {
        this.reviewId = reviewId;
        this.memberId = memberId;
        this.reason = reason;
        this.detail = detail == null || detail.isBlank() ? null : detail.strip();
        this.createdAt = Instant.now();
    }
}
