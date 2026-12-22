package com.pickeat.pickeatbackend.domain.restaurant.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

// 인허가 데이터로 찾은 폐업 의심. 행은 RestaurantClosureCandidateRepository.upsertPending으로만 만든다.
@Entity
@Table(name = "restaurant_closure_candidates")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RestaurantClosureCandidate {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, updatable = false)
    private Long restaurantId;

    @Column(nullable = false, updatable = false, length = 50)
    private String licenceNo;

    @Column(nullable = false, length = 300)
    private String licenceName;

    @Column(nullable = false, length = 500)
    private String licenceAddress;

    private LocalDate closedOn;

    @Column(length = 500)
    private String openElsewhereAddress;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private RestaurantReportStatus status;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    private Instant reviewedAt;

    public void review(boolean closed) {
        this.status = closed ? RestaurantReportStatus.ACCEPTED : RestaurantReportStatus.REJECTED;
        this.reviewedAt = Instant.now();
    }
}
