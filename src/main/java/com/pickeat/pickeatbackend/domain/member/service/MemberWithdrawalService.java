package com.pickeat.pickeatbackend.domain.member.service;

import com.pickeat.pickeatbackend.domain.member.exception.MemberErrorCode;
import com.pickeat.pickeatbackend.domain.review.storage.ReviewImageStorage;
import com.pickeat.pickeatbackend.global.exception.BusinessException;
import java.util.Map;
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

    private final PasswordEncoder passwordEncoder;
    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;
    private final ReviewImageStorage imageStorage;

    public void withdraw(Long memberId, String password) {
        transactionTemplate.executeWithoutResult(status -> deleteData(memberId, password));
        // 사진 삭제 전에 서버가 꺼져도 어떤 회원의 사진이 남았는지 찾을 수 있게 남긴다.
        log.info("회원 탈퇴 완료, 사진 삭제 시작 memberId={}", memberId);

        // DB를 먼저 확정한다. 사진부터 지우면 DB 삭제가 실패했을 때 되돌릴 수 없다.
        try {
            imageStorage.deleteAll(memberId);
        } catch (RuntimeException exception) {
            // ponytail: 자동 재시도는 없다. 이 로그를 보고 S3에서 직접 지운다(docs/OPERATIONS.md). 잦아지면 삭제 대기 테이블을 둔다.
            log.error("탈퇴 회원 사진 삭제 실패 memberId={}", memberId, exception);
        }
    }

    // refresh_tokens와 restaurant_reports는 회원, 사진·키워드·받은 좋아요는 후기, 후보·제외는 추천 세션을 따라 CASCADE로 지워진다.
    private void deleteData(Long memberId, String password) {
        // 잠근 뒤 비밀번호를 확인한다. 그사이 비밀번호를 바꾸거나, 두 번 탈퇴하거나, 새 Pick·후기를 넣는 요청은 기다린다.
        Map<String, Object> member = jdbcTemplate
                .queryForList("SELECT email, password FROM members WHERE id = ? FOR UPDATE", memberId).stream()
                .findFirst().orElseThrow(() -> new BusinessException(MemberErrorCode.MEMBER_NOT_FOUND));
        if (!passwordEncoder.matches(password, (String) member.get("password"))) {
            throw new BusinessException(MemberErrorCode.PASSWORD_MISMATCH);
        }
        jdbcTemplate.update("DELETE FROM review_likes WHERE member_id = ?", memberId);
        jdbcTemplate.update("DELETE FROM reviews WHERE member_id = ?", memberId);
        jdbcTemplate.update("DELETE FROM picks WHERE member_id = ?", memberId);
        jdbcTemplate.update("DELETE FROM recommendation_sessions WHERE member_id = ?", memberId);
        jdbcTemplate.update("DELETE FROM email_verifications WHERE email = ?", member.get("email"));
        jdbcTemplate.update("DELETE FROM members WHERE id = ?", memberId);
    }
}
