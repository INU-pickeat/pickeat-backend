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

@Service
@RequiredArgsConstructor
public class EmailVerificationService {

    private static final int MAX_FAILED_ATTEMPTS = 5;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final EmailVerificationRepository verificationRepository;
    private final MemberRepository memberRepository;
    private final PasswordEncoder passwordEncoder;
    private final JavaMailSender mailSender;

    @Value("${email-verification.from}")
    private String from;

    @Value("${email-verification.code-validity-ms}")
    private long codeValidityMs;

    @Value("${email-verification.signup-validity-ms}")
    private long signupValidityMs;

    @Value("${email-verification.resend-cooldown-ms}")
    private long resendCooldownMs;

    @Transactional
    public void sendCode(String email) {
        if (memberRepository.existsByEmail(email)) {
            throw new BusinessException(MemberErrorCode.DUPLICATE_EMAIL);
        }
        issueCode(email, EmailVerificationPurpose.SIGNUP, "[Pick Eat] 이메일 인증번호",
                "Pick Eat 이메일 인증번호는 %s입니다. 10분 안에 입력해 주세요.");
    }

    @Transactional
    public void sendPasswordResetCode(String email) {
        if (!memberRepository.existsByEmail(email)) {
            throw new BusinessException(MemberErrorCode.MEMBER_NOT_FOUND);
        }
        issueCode(email, EmailVerificationPurpose.PASSWORD_RESET, "[Pick Eat] 비밀번호 재설정 인증번호",
                "Pick Eat 비밀번호 재설정 인증번호는 %s입니다. 10분 안에 입력해 주세요.");
    }

    private void issueCode(String email, EmailVerificationPurpose purpose, String subject, String textFormat) {
        EmailVerification verification = verificationRepository.findByEmailForUpdate(email).orElse(null);
        Instant now = Instant.now();
        if (verification != null && verification.getSentAt().plusMillis(resendCooldownMs).isAfter(now)) {
            throw new BusinessException(MemberErrorCode.EMAIL_VERIFICATION_TOO_FREQUENT);
        }

        String code = "%06d".formatted(RANDOM.nextInt(1_000_000));
        if (verification == null) {
            verification = EmailVerification.builder()
                    .email(email)
                    .purpose(purpose)
                    .codeHash(passwordEncoder.encode(code))
                    .sentAt(now)
                    .expiresAt(now.plusMillis(codeValidityMs))
                    .build();
        } else {
            verification.replaceCode(passwordEncoder.encode(code), purpose, now, now.plusMillis(codeValidityMs));
        }
        verificationRepository.saveAndFlush(verification);

        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(email);
        message.setSubject(subject);
        message.setText(textFormat.formatted(code));
        try {
            mailSender.send(message);
        } catch (MailException exception) {
            throw new BusinessException(MemberErrorCode.EMAIL_DELIVERY_FAILED);
        }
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
        if (token == null || token.isBlank() || verificationRepository.deleteValidToken(
                email, AuthTokenService.hash(token), purpose, Instant.now()) != 1) {
            throw new BusinessException(MemberErrorCode.EMAIL_VERIFICATION_REQUIRED);
        }
    }
}
