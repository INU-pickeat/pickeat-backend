package com.pickeat.pickeatbackend.domain.member.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

// memberId가 blockedMemberId를 차단했다. 행은 MemberBlockRepository.insertIfAbsent로만 만든다.
@Entity
@Table(name = "member_blocks")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MemberBlock {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, updatable = false)
    private Long memberId;

    @Column(nullable = false, updatable = false)
    private Long blockedMemberId;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;
}
