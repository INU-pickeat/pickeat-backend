package com.pickeat.pickeatbackend.domain.member.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "email_verifications")
@Getter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class EmailVerification {

    @Id
    @Column(nullable = false, length = 255)
    private String email;

    @Column(name = "code_hash", nullable = false, length = 100)
    private String codeHash;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "verified_at")
    private Instant verifiedAt;

    @Column(name = "sent_at", nullable = false)
    private Instant sentAt;

    @Column(name = "failed_attempts", nullable = false)
    private int failedAttempts;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private EmailVerificationPurpose purpose;

    @Column(name = "token_hash", length = 64)
    private String tokenHash;

    public void replaceCode(String codeHash, EmailVerificationPurpose purpose, Instant sentAt, Instant expiresAt) {
        this.codeHash = codeHash;
        this.purpose = purpose;
        this.tokenHash = null;
        this.sentAt = sentAt;
        this.expiresAt = expiresAt;
        this.verifiedAt = null;
        this.failedAttempts = 0;
    }

    public void markVerified(String tokenHash, Instant now, Instant tokenExpiresAt) {
        this.tokenHash = tokenHash;
        this.verifiedAt = now;
        this.expiresAt = tokenExpiresAt;
    }

    public void recordFailedAttempt() {
        failedAttempts++;
    }

    public boolean isExpired(Instant now) {
        return !expiresAt.isAfter(now);
    }
}
