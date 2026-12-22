package com.pickeat.pickeatbackend.domain.member.repository;

import com.pickeat.pickeatbackend.domain.member.entity.EmailVerification;
import com.pickeat.pickeatbackend.domain.member.entity.EmailVerificationPurpose;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EmailVerificationRepository extends JpaRepository<EmailVerification, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select verification from EmailVerification verification where verification.email = :email")
    Optional<EmailVerification> findByEmailForUpdate(@Param("email") String email);

    // 발송 시각을 1970년으로 둔 빈 행이라 재발송 제한에 걸리지 않는다. 같은 트랜잭션에서 실제 값으로 채운다.
    @Modifying
    @Query(value = """
            INSERT INTO email_verifications (email, code_hash, expires_at, sent_at)
            VALUES (:email, '', to_timestamp(0), to_timestamp(0))
            ON CONFLICT (email) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(@Param("email") String email);

    // 그사이 확인을 마쳤거나 새로 발급된 번호는 지우지 않는다.
    @Modifying
    @Query("""
            delete from EmailVerification verification
            where verification.email = :email
              and verification.codeHash = :codeHash
              and verification.verifiedAt is null
            """)
    int deleteUnverifiedCode(@Param("email") String email, @Param("codeHash") String codeHash);

    @Modifying
    @Query("""
            delete from EmailVerification verification
            where verification.email = :email
              and verification.tokenHash = :tokenHash
              and verification.purpose = :purpose
              and verification.expiresAt > :now
            """)
    int deleteValidToken(
            @Param("email") String email,
            @Param("tokenHash") String tokenHash,
            @Param("purpose") EmailVerificationPurpose purpose,
            @Param("now") Instant now
    );

    // ponytail: 웹이 verificationToken을 보내기 전까지의 임시 경로(2026-12-22 장애 복구). 웹 배포 후 삭제한다.
    @Modifying
    @Query("""
            delete from EmailVerification verification
            where verification.email = :email
              and verification.verifiedAt is not null
              and verification.purpose = :purpose
              and verification.expiresAt > :now
            """)
    int deleteVerified(
            @Param("email") String email,
            @Param("purpose") EmailVerificationPurpose purpose,
            @Param("now") Instant now
    );
}
