package com.pickeat.pickeatbackend.domain.member.repository;

import com.pickeat.pickeatbackend.domain.member.dto.BlockedMemberResponse;
import com.pickeat.pickeatbackend.domain.member.entity.MemberBlock;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MemberBlockRepository extends JpaRepository<MemberBlock, Long> {

    @Modifying
    @Query(value = """
            INSERT INTO member_blocks (member_id, blocked_member_id)
            VALUES (:memberId, :blockedMemberId)
            ON CONFLICT (member_id, blocked_member_id) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(@Param("memberId") Long memberId, @Param("blockedMemberId") Long blockedMemberId);

    @Modifying
    @Query("DELETE FROM MemberBlock b WHERE b.memberId = :memberId AND b.blockedMemberId = :blockedMemberId")
    int deleteBlock(@Param("memberId") Long memberId, @Param("blockedMemberId") Long blockedMemberId);

    @Query("""
            SELECT new com.pickeat.pickeatbackend.domain.member.dto.BlockedMemberResponse(
                m.id, m.nickname, m.profileImageUrl, b.createdAt)
            FROM MemberBlock b JOIN Member m ON m.id = b.blockedMemberId
            WHERE b.memberId = :memberId
            ORDER BY b.id DESC
            """)
    List<BlockedMemberResponse> findBlockedMembers(@Param("memberId") Long memberId);
}
