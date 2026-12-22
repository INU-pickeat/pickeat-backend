package com.pickeat.pickeatbackend.domain.member.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pickeat.pickeatbackend.domain.member.dto.EmailVerificationConfirmResponse;
import com.pickeat.pickeatbackend.domain.member.entity.EmailVerification;
import com.pickeat.pickeatbackend.domain.member.entity.EmailVerificationPurpose;
import com.pickeat.pickeatbackend.domain.member.exception.MemberErrorCode;
import com.pickeat.pickeatbackend.domain.member.repository.EmailVerificationRepository;
import com.pickeat.pickeatbackend.domain.member.repository.MemberRepository;
import com.pickeat.pickeatbackend.global.exception.BusinessException;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@ExtendWith(MockitoExtension.class)
class EmailVerificationServiceTest {

    @Mock EmailVerificationRepository verificationRepository;
    @Mock MemberRepository memberRepository;
    @Mock PasswordEncoder passwordEncoder;
    @Mock JavaMailSender mailSender;

    private EmailVerificationService service;

    @BeforeEach
    void setUp() {
        service = new EmailVerificationService(
                verificationRepository, memberRepository, passwordEncoder, mailSender,
                new TransactionTemplate(mock(PlatformTransactionManager.class)));
        ReflectionTestUtils.setField(service, "from", "cki08543@gmail.com");
        ReflectionTestUtils.setField(service, "codeValidityMs", 600_000L);
        ReflectionTestUtils.setField(service, "signupValidityMs", 1_800_000L);
        ReflectionTestUtils.setField(service, "resendCooldownMs", 60_000L);
    }

    private void stubEmptyRow() {
        when(verificationRepository.findByEmailForUpdate("test@pickeat.com")).thenReturn(Optional.of(
                EmailVerification.builder().email("test@pickeat.com").codeHash("")
                        .sentAt(Instant.EPOCH).expiresAt(Instant.EPOCH).build()));
    }

    @Test
    @DisplayName("6자리 인증번호를 암호화해 저장하고 메일로 보낸다")
    void sendsHashedVerificationCode() {
        stubEmptyRow();
        when(passwordEncoder.encode(anyString())).thenReturn("encoded-code");

        service.sendCode("test@pickeat.com");

        ArgumentCaptor<String> codeCaptor = ArgumentCaptor.forClass(String.class);
        verify(passwordEncoder).encode(codeCaptor.capture());
        assertThat(codeCaptor.getValue()).matches("\\d{6}");

        ArgumentCaptor<SimpleMailMessage> messageCaptor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(messageCaptor.capture());
        assertThat(messageCaptor.getValue().getFrom()).isEqualTo("cki08543@gmail.com");
        assertThat(messageCaptor.getValue().getTo()).containsExactly("test@pickeat.com");
        assertThat(messageCaptor.getValue().getText()).contains(codeCaptor.getValue());
    }

    @Test
    @DisplayName("메일 발송에 실패하면 저장한 인증번호를 지우고 발송 실패를 알린다")
    void deletesSavedCodeWhenDeliveryFails() {
        stubEmptyRow();
        when(passwordEncoder.encode(anyString())).thenReturn("encoded-code");
        doThrow(new MailSendException("timeout")).when(mailSender).send(any(SimpleMailMessage.class));

        assertThatThrownBy(() -> service.sendCode("test@pickeat.com"))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(MemberErrorCode.EMAIL_DELIVERY_FAILED));
        verify(verificationRepository).deleteUnverifiedCode("test@pickeat.com", "encoded-code");
    }

    @Test
    @DisplayName("올바른 인증번호를 확인하면 토큰 해시와 만료 시각을 저장한다")
    void confirmsCodeAndStoresOnlyTokenHash() {
        Instant now = Instant.now();
        EmailVerification verification = EmailVerification.builder()
                .email("test@pickeat.com")
                .codeHash("encoded-code")
                .sentAt(now)
                .expiresAt(now.plusSeconds(600))
                .purpose(EmailVerificationPurpose.SIGNUP)
                .build();
        when(verificationRepository.findByEmailForUpdate("test@pickeat.com")).thenReturn(Optional.of(verification));
        when(passwordEncoder.matches("123456", "encoded-code")).thenReturn(true);

        EmailVerificationConfirmResponse response = service.confirm("test@pickeat.com", "123456");

        assertThat(verification.getTokenHash()).isEqualTo(AuthTokenService.hash(response.verificationToken()));
        assertThat(verification.getExpiresAt()).isEqualTo(response.expiresAt())
                .isEqualTo(verification.getVerifiedAt().plusSeconds(1800));
    }

    @Test
    @DisplayName("비밀번호 재설정 인증번호는 가입한 이메일에만 보낸다")
    void sendsPasswordResetCodeOnlyToExistingMember() {
        when(memberRepository.existsByEmail("none@pickeat.com")).thenReturn(false);
        assertThatThrownBy(() -> service.sendPasswordResetCode("none@pickeat.com"))
                .isInstanceOf(BusinessException.class);

        stubEmptyRow();
        when(memberRepository.existsByEmail("test@pickeat.com")).thenReturn(true);
        when(passwordEncoder.encode(anyString())).thenReturn("encoded-code");
        service.sendPasswordResetCode("test@pickeat.com");

        ArgumentCaptor<SimpleMailMessage> messageCaptor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(messageCaptor.capture());
        assertThat(messageCaptor.getValue().getSubject()).contains("비밀번호 재설정");
        assertThat(messageCaptor.getValue().getText()).containsPattern("\\d{6}");
    }
}
