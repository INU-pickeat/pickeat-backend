package com.pickeat.pickeatbackend.domain.member.service;

import com.pickeat.pickeatbackend.domain.member.dto.BlockedMemberResponse;
import com.pickeat.pickeatbackend.domain.member.exception.MemberErrorCode;
import com.pickeat.pickeatbackend.domain.member.repository.MemberBlockRepository;
import com.pickeat.pickeatbackend.domain.member.repository.MemberRepository;
import com.pickeat.pickeatbackend.global.exception.BusinessException;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 작성자 차단. 차단한 쪽에서만 상대의 후기와 좋아요 알림이 사라지고, 상대에게는 알리지 않는다. */
@Service
@RequiredArgsConstructor
public class MemberBlockService {

    private final MemberRepository memberRepository;
    private final MemberBlockRepository memberBlockRepository;

    @Transactional
    public void block(Long memberId, Long blockedMemberId) {
        if (memberId.equals(blockedMemberId)) {
            throw new BusinessException(MemberErrorCode.SELF_BLOCK);
        }
        if (!memberRepository.existsById(blockedMemberId)) {
            throw new BusinessException(MemberErrorCode.MEMBER_NOT_FOUND);
        }
        memberBlockRepository.insertIfAbsent(memberId, blockedMemberId);
    }

    @Transactional
    public void unblock(Long memberId, Long blockedMemberId) {
        memberBlockRepository.deleteBlock(memberId, blockedMemberId);
    }

    @Transactional(readOnly = true)
    public List<BlockedMemberResponse> getBlockedMembers(Long memberId) {
        return memberBlockRepository.findBlockedMembers(memberId);
    }
}
