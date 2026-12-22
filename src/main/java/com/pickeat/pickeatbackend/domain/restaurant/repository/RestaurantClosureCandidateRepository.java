package com.pickeat.pickeatbackend.domain.restaurant.repository;

import com.pickeat.pickeatbackend.domain.restaurant.dto.ClosureCandidateResponse;
import com.pickeat.pickeatbackend.domain.restaurant.entity.RestaurantClosureCandidate;
import com.pickeat.pickeatbackend.domain.restaurant.entity.RestaurantReportStatus;
import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RestaurantClosureCandidateRepository extends JpaRepository<RestaurantClosureCandidate, Long> {

    // 두 번 눌러도 먼저 처리한 판정만 남도록 잠근다.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<RestaurantClosureCandidate> findByIdAndStatus(Long id, RestaurantReportStatus status);

    @Query("""
            SELECT new com.pickeat.pickeatbackend.domain.restaurant.dto.ClosureCandidateResponse(
                c.id, r.id, r.name, r.address, c.licenceName, c.licenceAddress, c.closedOn,
                c.openElsewhereAddress, c.createdAt)
            FROM RestaurantClosureCandidate c JOIN Restaurant r ON r.id = c.restaurantId
            WHERE c.status = com.pickeat.pickeatbackend.domain.restaurant.entity.RestaurantReportStatus.PENDING
              AND r.excludedAt IS NULL
            ORDER BY c.closedOn DESC NULLS LAST, c.id DESC
            """)
    List<ClosureCandidateResponse> findPending();

    // 점검 대상은 추천에 남은 식당뿐이다. ACCEPTED인데 다시 왔다면 제외가 풀린 것이므로 되살리고, REJECTED(영업 중)만 그대로 둔다.
    @Modifying
    @Query(value = """
            INSERT INTO restaurant_closure_candidates
                (restaurant_id, licence_no, licence_name, licence_address, closed_on, open_elsewhere_address)
            VALUES (:restaurantId, :licenceNo, :licenceName, :licenceAddress, :closedOn, :openElsewhereAddress)
            ON CONFLICT (restaurant_id, licence_no) DO UPDATE
                SET open_elsewhere_address = EXCLUDED.open_elsewhere_address, status = 'PENDING', reviewed_at = NULL
                WHERE restaurant_closure_candidates.status <> 'REJECTED'
            """, nativeQuery = true)
    int upsertPending(
            @Param("restaurantId") Long restaurantId, @Param("licenceNo") String licenceNo,
            @Param("licenceName") String licenceName, @Param("licenceAddress") String licenceAddress,
            @Param("closedOn") LocalDate closedOn, @Param("openElsewhereAddress") String openElsewhereAddress);

    @Modifying
    @Query("""
            DELETE FROM RestaurantClosureCandidate c
            WHERE c.restaurantId = :restaurantId AND c.licenceNo <> :keepLicenceNo
              AND c.status = com.pickeat.pickeatbackend.domain.restaurant.entity.RestaurantReportStatus.PENDING
            """)
    int deletePendingExcept(@Param("restaurantId") Long restaurantId, @Param("keepLicenceNo") String keepLicenceNo);
}
