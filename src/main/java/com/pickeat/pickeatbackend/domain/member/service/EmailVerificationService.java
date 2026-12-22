package com.pickeat.pickeatbackend.domain.member.service;

import com.pickeat.pickeatbackend.domain.member.dto.EmailVerificationConfirmResponse;
import com.pickeat.pickeatbackend.domain.member.entity.EmailVerification;
import com.pickeat.pickeatbackend.domain.member.entity.EmailVerificationPurpose;
import com.pickeat.pickeatbackend.domain.member.exception.MemberErrorCode;
import com.pickeat.pickeatbackend.domain.member.repository.EmailVerificationRepository;
import com.pickeat.pickeatbackend.domain.member.repository.MemberRepository;
import com.pickeat.pickeatbackend.global.exception.BusinessException;
import java.security.SecureRandom;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
public class EmailVerificationService {

    private static final int MAX_FAILED_ATTEMPTS = 5;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final EmailVerificationRepository verificationRepository;
    private final MemberRepository memberRepository;
    private final PasswordEncoder passwordEncoder;
    private final JavaMailSender mailSender;
    private final TransactionTemplate transactionTemplate;

    @Value("${email-verification.from}")
    private String from;

    @Value("${email-verification.code-validity-ms}")
    private long codeValidityMs;

    @Value("${email-verification.signup-validity-ms}")
    private long signupValidityMs;

    @Value("${email-verification.resend-cooldown-ms}")
    private long resendCooldownMs;

    public void sendCode(String email) {
        if (memberRepository.existsByEmail(email)) {
            throw new BusinessException(MemberErrorCode.DUPLICATE_EMAIL);
        }
        issueCode(email, EmailVerificationPurpose.SIGNUP, "[Pick Eat] 이메일 인증번호",
                "Pick Eat 이메일 인증번호는 %s입니다. 10분 안에 입력해 주세요.");
    }

    public void sendPasswordResetCode(String email) {
        if (!memberRepository.existsByEmail(email)) {
            throw new BusinessException(MemberErrorCode.MEMBER_NOT_FOUND);
        }
        issueCode(email, EmailVerificationPurpose.PASSWORD_RESET, "[Pick Eat] 비밀번호 재설정 인증번호",
                "Pick Eat 비밀번호 재설정 인증번호는 %s입니다. 10분 안에 입력해 주세요.");
    }

    // 메일 서버 응답을 기다리는 동안 DB 커넥션과 행 잠금을 잡지 않도록 인증번호를 먼저 커밋하고 발송한다.
    private void issueCode(String email, EmailVerificationPurpose purpose, String subject, String textFormat) {
        String code = "%06d".formatted(RANDOM.nextInt(1_000_000));
        String codeHash = passwordEncoder.encode(code);
        transactionTemplate.executeWithoutResult(status -> saveCode(email, purpose, codeHash));

        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(email);
        message.setSubject(subject);
        message.setText(textFormat.formatted(code));
        try {
            mailSender.send(message);
        } catch (MailException exception) {
            // 받지 못한 번호 때문에 재발송 제한(1분)에 걸리지 않게 지운다.
            transactionTemplate.executeWithoutResult(
                    status -> verificationRepository.deleteUnverifiedCode(email, codeHash));
            throw new BusinessException(MemberErrorCode.EMAIL_DELIVERY_FAILED);
        }
    }

    private void saveCode(String email, EmailVerificationPurpose purpose, String codeHash) {
        // 처음 요청하는 이메일도 잠글 행이 있어야 동시 요청 중 하나만 재발송 제한을 통과한다.
        verificationRepository.insertIfAbsent(email);
        EmailVerification verification = verificationRepository.findByEmailForUpdate(email).orElseThrow();
        Instant now = Instant.now();
        if (verification.getSentAt().plusMillis(resendCooldownMs).isAfter(now)) {
            throw new BusinessException(MemberErrorCode.EMAIL_VERIFICATION_TOO_FREQUENT);
        }
        verification.replaceCode(codeHash, purpose, now, now.plusMillis(codeValidityMs));
    }

    @Transactional(noRollbackFor = BusinessException.class)
    public EmailVerificationConfirmResponse confirm(String email, String code) {
        // 같은 행의 확인 요청을 직렬화해 실패 횟수와 발급 상태를 함께 보장한다.
        EmailVerification verification = verificationRepository.findByEmailForUpdate(email)
                .orElseThrow(() -> new BusinessException(MemberErrorCode.EMAIL_VERIFICATION_REQUIRED));
        Instant now = Instant.now();

        if (verification.getPurpose() == null) {
            throw new BusinessException(MemberErrorCode.EMAIL_VERIFICATION_REQUIRED);
        }
        if (verification.isExpired(now)) {
            verificationRepository.delete(verification);
            throw new BusinessException(MemberErrorCode.EXPIRED_EMAIL_VERIFICATION_CODE);
        }
        if (verification.getVerifiedAt() != null || verification.getFailedAttempts() >= MAX_FAILED_ATTEMPTS) {
            throw new BusinessException(MemberErrorCode.INVALID_EMAIL_VERIFICATION_CODE);
        }
        if (!passwordEncoder.matches(code, verification.getCodeHash())) {
            verification.recordFailedAttempt();
            throw new BusinessException(MemberErrorCode.INVALID_EMAIL_VERIFICATION_CODE);
        }

        String token = AuthTokenService.generateToken();
        Instant verifiedAt = Instant.now();
        Instant expiresAt = verifiedAt.plusMillis(signupValidityMs);
        verification.markVerified(AuthTokenService.hash(token), verifiedAt, expiresAt);
        return new EmailVerificationConfirmResponse(token, expiresAt);
    }

    @Transactional
    public void consume(String email, String token, EmailVerificationPurpose purpose) {
        // ponytail: 토큰 없는 요청은 웹이 토큰을 보내기 전까지 예전처럼 "30분 안에 같은 용도로 인증됨"만 확인한다.
        // 계정 탈취 취약점이 이 경로로 다시 열려 있으므로 웹 배포 직후 토큰 필수로 되돌린다.
        int consumed = token == null || token.isBlank()
                ? verificationRepository.deleteVerified(email, purpose, Instant.now())
                : verificationRepository.deleteValidToken(email, AuthTokenService.hash(token), purpose, Instant.now());
        if (consumed != 1) {
            throw new BusinessException(MemberErrorCode.EMAIL_VERIFICATION_REQUIRED);
        }
    }
}
