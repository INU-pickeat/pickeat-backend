package com.pickeat.pickeatbackend.domain.review.repository;

import com.pickeat.pickeatbackend.domain.review.entity.Review;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReviewRepository extends JpaRepository<Review, Long> {

    // 다른 사람에게 보이는 후기. 공개 조회 쿼리는 모두 이 조건을 붙인다.
    String VISIBLE = """
             r.visibility = com.pickeat.pickeatbackend.domain.review.entity.ReviewVisibility.PUBLIC
              AND r.hiddenAt IS NULL
            """;

    // 보는 사람이 차단한 작성자의 후기와 직접 신고한 후기를 뺀다. 로그인하지 않았으면 viewerId는 null이고 모두 보인다.
    String VISIBLE_TO_VIEWER = VISIBLE + """
              AND NOT EXISTS (SELECT 1 FROM MemberBlock b
                              WHERE b.memberId = :viewerId AND b.blockedMemberId = r.member.id)
              AND NOT EXISTS (SELECT 1 FROM ReviewReport p
                              WHERE p.memberId = :viewerId AND p.reviewId = r.id)
            """;

    boolean existsByPickId(Long pickId);

    // Pick마다 연결된 후기 id. Pick 지도에서 핀을 눌렀을 때 후기 상세로 이동하는 데 쓴다.
    @Query("""
            SELECT new com.pickeat.pickeatbackend.domain.review.repository.PickReviewId(r.pick.id, r.id)
            FROM Review r
            WHERE r.pick.id IN :pickIds
            """)
    List<PickReviewId> findIdsByPickIds(@Param("pickIds") Collection<Long> pickIds);

    @EntityGraph(attributePaths = {"restaurant", "pick"})
    Optional<Review> findByIdAndMemberId(Long id, Long memberId);

    @EntityGraph(attributePaths = {"restaurant", "pick"})
    List<Review> findByMemberIdAndPickSelectedAtGreaterThanEqualOrderByPickSelectedAtDescIdDesc(
            Long memberId, Instant since);

    @Query("SELECT r FROM Review r JOIN FETCH r.restaurant JOIN FETCH r.member WHERE r.id = :id")
    Optional<Review> findDetailById(@Param("id") Long id);

    // 공개 피드 첫 페이지: 최신순(id DESC).
    @Query("""
            SELECT r FROM Review r JOIN FETCH r.restaurant JOIN FETCH r.member
            WHERE""" + VISIBLE_TO_VIEWER + """
            ORDER BY r.id DESC
            """)
    List<Review> findPublicFeed(@Param("viewerId") Long viewerId, Pageable pageable);

    // 공개 피드 다음 페이지: cursor(이전 페이지 마지막 reviewId)보다 오래된 후기.
    @Query("""
            SELECT r FROM Review r JOIN FETCH r.restaurant JOIN FETCH r.member
            WHERE""" + VISIBLE_TO_VIEWER + """
              AND r.id < :cursor
            ORDER BY r.id DESC
            """)
    List<Review> findPublicFeedBefore(@Param("viewerId") Long viewerId, @Param("cursor") Long cursor,
                                      Pageable pageable);

    // 식당별 후기 요약은 공개 후기만 집계한다. 건수와 키워드는 누가 보든 같다.
    @Query("SELECT COUNT(r) FROM Review r WHERE r.restaurant.id = :restaurantId AND" + VISIBLE)
    long countPublicByRestaurantId(@Param("restaurantId") Long restaurantId);

    // 식당의 공개 후기에서 키워드별로 고른 건수. 상위 키워드 정렬은 ReviewSummaryService에서 한다.
    @Query("""
            SELECT new com.pickeat.pickeatbackend.domain.review.repository.ReviewKeywordCount(k, COUNT(r))
            FROM Review r JOIN r.keywords k
            WHERE r.restaurant.id = :restaurantId
              AND""" + VISIBLE + """
            GROUP BY k
            """)
    List<ReviewKeywordCount> countPublicKeywordsByRestaurantId(@Param("restaurantId") Long restaurantId);

    // 식당마다 본문이 있는 가장 최근 공개 후기 한 건. 대표 한줄평의 원본이다.
    // 본문은 선택 입력(2026-11-03)이라 본문 없는 후기는 건너뛴다.
    @Query("""
            SELECT latest FROM Review latest
            WHERE latest.id IN (
                SELECT MAX(r.id) FROM Review r
                WHERE r.restaurant.id IN :restaurantIds
                  AND r.content IS NOT NULL
                  AND""" + VISIBLE_TO_VIEWER + """
                GROUP BY r.restaurant.id
            )
            """)
    List<Review> findLatestPublicByRestaurantIds(@Param("restaurantIds") Collection<Long> restaurantIds,
                                                 @Param("viewerId") Long viewerId);
}
