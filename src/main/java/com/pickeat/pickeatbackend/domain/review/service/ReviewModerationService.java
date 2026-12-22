package com.pickeat.pickeatbackend.domain.review.service;

import com.pickeat.pickeatbackend.domain.review.dto.ReportedReviewResponse;
import com.pickeat.pickeatbackend.domain.review.dto.ReviewModerationRequest.Action;
import com.pickeat.pickeatbackend.domain.review.dto.ReviewReportRequest;
import com.pickeat.pickeatbackend.domain.review.entity.Review;
import com.pickeat.pickeatbackend.domain.review.entity.ReviewReport;
import com.pickeat.pickeatbackend.domain.review.exception.ReviewErrorCode;
import com.pickeat.pickeatbackend.domain.review.repository.ReviewReportRepository;
import com.pickeat.pickeatbackend.domain.review.repository.ReviewRepository;
import com.pickeat.pickeatbackend.global.exception.BusinessException;
import java.sql.Array;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 후기 신고 접수와 관리자 처리. 신고만으로는 숨기지 않고 운영자가 확인한 뒤 숨긴다. */
@Service
@RequiredArgsConstructor
public class ReviewModerationService {

    private final ReviewRepository reviewRepository;
    private final ReviewReportRepository reviewReportRepository;
    private final JdbcTemplate jdbcTemplate;

    @Transactional
    public void report(Long reviewId, ReviewReportRequest request, Long memberId) {
        Review review = reviewRepository.findById(reviewId)
                .filter(found -> found.isPublic() || found.isWrittenBy(memberId))
                .orElseThrow(() -> new BusinessException(ReviewErrorCode.REVIEW_NOT_FOUND));
        if (review.isWrittenBy(memberId)) {
            throw new BusinessException(ReviewErrorCode.OWN_REVIEW_REPORT);
        }
        if (reviewReportRepository.existsByReviewIdAndMemberId(reviewId, memberId)) {
            throw new BusinessException(ReviewErrorCode.REVIEW_ALREADY_REPORTED);
        }
        try {
            reviewReportRepository.saveAndFlush(
                    new ReviewReport(reviewId, memberId, request.reason(), request.detail()));
        } catch (DataIntegrityViolationException e) {
            // 동시에 두 번 눌러 유니크 제약에 걸린 경우
            throw new BusinessException(ReviewErrorCode.REVIEW_ALREADY_REPORTED);
        }
    }

    // 처리할 신고가 있는 후기를 먼저, 되돌릴 수 있게 숨긴 후기도 함께 준다.
    // ponytail: 100건까지만 준다. 넘치면 관리자 목록에 페이지를 넣는다.
    @Transactional(readOnly = true)
    public List<ReportedReviewResponse> reported() {
        return jdbcTemplate.query("""
                SELECT r.id, s.name, m.id AS author_id, m.nickname, m.profile_image_url, r.content, r.hidden_at,
                       ARRAY(SELECT i.image_url FROM review_images i WHERE i.review_id = r.id ORDER BY i.display_order) AS images,
                       p.pending, p.reports
                FROM reviews r
                JOIN restaurants s ON s.id = r.restaurant_id
                JOIN members m ON m.id = r.member_id
                CROSS JOIN LATERAL (
                    SELECT count(*) FILTER (WHERE status = 'PENDING') AS pending,
                           coalesce(array_agg(reason || coalesce(': ' || detail, '') ORDER BY id), '{}') AS reports
                    FROM review_reports WHERE review_id = r.id
                ) p
                WHERE p.pending > 0 OR r.hidden_at IS NOT NULL
                ORDER BY p.pending DESC, r.id DESC
                LIMIT 100
                """, (rs, row) -> {
            Timestamp hiddenAt = rs.getTimestamp("hidden_at");
            return new ReportedReviewResponse(rs.getLong("id"), rs.getString("name"), rs.getLong("author_id"),
                    rs.getString("nickname"), rs.getString("profile_image_url"), rs.getString("content"),
                    strings(rs.getArray("images")), rs.getLong("pending"), strings(rs.getArray("reports")),
                    hiddenAt == null ? null : hiddenAt.toInstant());
        });
    }

    // DISMISS는 숨김을 건드리지 않는다. 다른 창에서 이미 숨긴 후기가 오래된 화면의 "문제 없음"으로 다시 보이면 안 된다.
    @Transactional
    public void moderate(Long reviewId, Action action) {
        int updated = jdbcTemplate.update("""
                UPDATE reviews SET hidden_at = CASE ? WHEN 'HIDE' THEN now() WHEN 'DISMISS' THEN hidden_at END
                WHERE id = ?
                """, action.name(), reviewId);
        if (updated == 0) {
            throw new BusinessException(ReviewErrorCode.REVIEW_NOT_FOUND);
        }
        jdbcTemplate.update(
                "UPDATE review_reports SET status = ?, reviewed_at = now() WHERE review_id = ? AND status = 'PENDING'",
                action == Action.HIDE ? "ACCEPTED" : "REJECTED", reviewId);
    }

    private static List<String> strings(Array array) throws SQLException {
        return List.of((String[]) array.getArray());
    }
}
