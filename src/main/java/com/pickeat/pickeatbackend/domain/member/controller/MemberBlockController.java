package com.pickeat.pickeatbackend.domain.member.controller;

import com.pickeat.pickeatbackend.domain.member.dto.BlockedMemberResponse;
import com.pickeat.pickeatbackend.domain.member.service.MemberBlockService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class MemberBlockController {

    private final MemberBlockService memberBlockService;

    // 이미 차단했어도 204다.
    @PostMapping("/members/{blockedMemberId}/block")
    public ResponseEntity<Void> block(
            @PathVariable Long blockedMemberId,
            @AuthenticationPrincipal Long memberId
    ) {
        memberBlockService.block(memberId, blockedMemberId);
        return ResponseEntity.noContent().build();
    }

    // 차단한 적이 없어도 204다.
    @DeleteMapping("/members/{blockedMemberId}/block")
    public ResponseEntity<Void> unblock(
            @PathVariable Long blockedMemberId,
            @AuthenticationPrincipal Long memberId
    ) {
        memberBlockService.unblock(memberId, blockedMemberId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me/blocks")
    public List<BlockedMemberResponse> getBlockedMembers(@AuthenticationPrincipal Long memberId) {
        return memberBlockService.getBlockedMembers(memberId);
    }
}
