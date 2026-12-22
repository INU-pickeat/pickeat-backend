package com.pickeat.pickeatbackend.domain.review.repository;

import com.pickeat.pickeatbackend.domain.review.entity.ReviewLike;
import java.util.Collection;
import java.util.List;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReviewLikeRepository extends JpaRepository<ReviewLike, Long> {

    long countByReviewId(Long reviewId);

    boolean existsByReviewIdAndMemberId(Long reviewId, Long memberId);

    // 같은 사용자가 동시에 두 번 눌러도 한 행만 남도록 DB 유니크 제약에 맡긴다.
    @Modifying
    @Query(value = """
            INSERT INTO review_likes (review_id, member_id)
            VALUES (:reviewId, :memberId)
            ON CONFLICT (review_id, member_id) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(@Param("reviewId") Long reviewId, @Param("memberId") Long memberId);

    @Modifying
    @Query("DELETE FROM ReviewLike l WHERE l.review.id = :reviewId AND l.member.id = :memberId")
    int deleteByReviewAndMember(@Param("reviewId") Long reviewId, @Param("memberId") Long memberId);

    @Query("""
            SELECT new com.pickeat.pickeatbackend.domain.review.repository.ReviewLikeStats(
                l.review.id, COUNT(l.review.id), COUNT(l.member.id) FILTER (WHERE l.member.id = :memberId) > 0)
            FROM ReviewLike l
            WHERE l.review.id IN :reviewIds
            GROUP BY l.review.id
            """)
    List<ReviewLikeStats> findLikeStats(@Param("memberId") Long memberId, @Param("reviewIds") Collection<Long> reviewIds);

    // 알림: 내 후기에 다른 사람이 누른 좋아요를 최신순으로 읽는다. 좋아요를 취소하면 알림도 사라지고, 차단한 회원의 좋아요는 빠진다.
    @Query("""
            SELECT new com.pickeat.pickeatbackend.domain.review.repository.LikeNotification(
                r.id, r.restaurant.name, m.nickname, m.profileImageUrl, l.createdAt)
            FROM ReviewLike l JOIN l.review r JOIN l.member m
            WHERE r.member.id = :memberId AND m.id <> :memberId
              AND NOT EXISTS (SELECT 1 FROM MemberBlock b
                              WHERE b.memberId = :memberId AND b.blockedMemberId = m.id)
            ORDER BY l.createdAt DESC, l.id DESC
            """)
    List<LikeNotification> findLikeNotifications(@Param("memberId") Long memberId, Limit limit);
}
