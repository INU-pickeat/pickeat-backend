package com.pickeat.pickeatbackend.domain.restaurant.service;

import com.pickeat.pickeatbackend.domain.restaurant.client.FoodLicence;
import com.pickeat.pickeatbackend.domain.restaurant.dto.ClosureCandidateResponse;
import com.pickeat.pickeatbackend.domain.restaurant.entity.Restaurant;
import com.pickeat.pickeatbackend.domain.restaurant.entity.RestaurantClosureCandidate;
import com.pickeat.pickeatbackend.domain.restaurant.entity.RestaurantReportStatus;
import com.pickeat.pickeatbackend.domain.restaurant.exception.RestaurantErrorCode;
import com.pickeat.pickeatbackend.domain.restaurant.repository.RestaurantClosureCandidateRepository;
import com.pickeat.pickeatbackend.domain.restaurant.repository.RestaurantRepository;
import com.pickeat.pickeatbackend.global.exception.BusinessException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ClosureCandidateService {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final RestaurantClosureCandidateRepository candidateRepository;
    private final RestaurantRepository restaurantRepository;

    @Transactional(readOnly = true)
    public List<ClosureCandidateResponse> pending() {
        return candidateRepository.findPending();
    }

    @Transactional
    public void suspect(Long restaurantId, FoodLicence licence, String openElsewhereAddress) {
        candidateRepository.deletePendingExcept(restaurantId, licence.licenceNo());
        candidateRepository.upsertPending(restaurantId, licence.licenceNo(), licence.name(), licence.displayAddress(),
                licence.closedOn(), openElsewhereAddress);
    }

    // 이번 점검에서 폐업으로 보이지 않으면, 아직 확인하지 않은 지난 의심은 지운다.
    @Transactional
    public void clear(Long restaurantId) {
        candidateRepository.deletePendingExcept(restaurantId, "");
    }

    @Transactional
    public void review(Long candidateId, boolean closed) {
        RestaurantClosureCandidate candidate = candidateRepository
                .findByIdAndStatus(candidateId, RestaurantReportStatus.PENDING)
                .orElseThrow(() -> new BusinessException(RestaurantErrorCode.CLOSURE_CANDIDATE_NOT_FOUND));
        candidate.review(closed);
        if (closed) {
            Restaurant restaurant = restaurantRepository.findById(candidate.getRestaurantId())
                    .orElseThrow(() -> new BusinessException(RestaurantErrorCode.RESTAURANT_NOT_FOUND));
            restaurant.excludeByOperator("폐업 확인 (" + LocalDate.now(SEOUL) + " 인허가 대조)");
        }
    }
}
