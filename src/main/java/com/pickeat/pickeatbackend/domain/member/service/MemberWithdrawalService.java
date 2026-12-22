package com.pickeat.pickeatbackend.domain.member.service;

import com.pickeat.pickeatbackend.domain.member.entity.Member;
import com.pickeat.pickeatbackend.domain.member.exception.MemberErrorCode;
import com.pickeat.pickeatbackend.domain.member.repository.MemberRepository;
import com.pickeat.pickeatbackend.domain.review.storage.ReviewImageStorage;
import com.pickeat.pickeatbackend.global.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** 회원과 회원이 남긴 데이터를 모두 지운다. 공개 후기도 남기지 않는다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class MemberWithdrawalService {

    private final MemberRepository memberRepository;
    private final PasswordEncoder passwordEncoder;
    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;
    private final ReviewImageStorage imageStorage;

    public void withdraw(Long memberId, String password) {
        Member member = memberRepository.findById(memberId)
                .orElseThrow(() -> new BusinessException(MemberErrorCode.MEMBER_NOT_FOUND));
        if (!passwordEncoder.matches(password, member.getPassword())) {
            throw new BusinessException(MemberErrorCode.PASSWORD_MISMATCH);
        }

        transactionTemplate.executeWithoutResult(status -> deleteData(memberId, member.getEmail()));

        // DB를 먼저 확정한다. 사진부터 지우면 DB 삭제가 실패했을 때 되돌릴 수 없다.
        try {
            imageStorage.deleteAll(memberId);
        } catch (RuntimeException exception) {
            // ponytail: 자동 재시도는 없다. 이 로그를 보고 S3에서 직접 지운다(docs/OPERATIONS.md). 잦아지면 삭제 대기 테이블을 둔다.
            log.error("탈퇴 회원 사진 삭제 실패 memberId={}", memberId, exception);
        }
    }

    // refresh_tokens와 restaurant_reports는 회원, 사진·키워드·받은 좋아요는 후기, 후보·제외는 추천 세션을 따라 CASCADE로 지워진다.
    private void deleteData(Long memberId, String email) {
        // 지우는 사이 다른 요청이 이 회원의 Pick·후기를 새로 넣지 못하게 잠근다.
        jdbcTemplate.queryForList("SELECT id FROM members WHERE id = ? FOR UPDATE", memberId);
        jdbcTemplate.update("DELETE FROM review_likes WHERE member_id = ?", memberId);
        jdbcTemplate.update("DELETE FROM reviews WHERE member_id = ?", memberId);
        jdbcTemplate.update("DELETE FROM picks WHERE member_id = ?", memberId);
        jdbcTemplate.update("DELETE FROM recommendation_sessions WHERE member_id = ?", memberId);
        jdbcTemplate.update("DELETE FROM email_verifications WHERE email = ?", email);
        jdbcTemplate.update("DELETE FROM members WHERE id = ?", memberId);
    }
}
