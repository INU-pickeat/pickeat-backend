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
}
