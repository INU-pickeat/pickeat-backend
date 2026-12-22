package com.pickeat.pickeatbackend.domain.restaurant.dto;

import java.time.Instant;
import java.time.LocalDate;

/** 관리자 폐업 의심 목록 한 줄. openElsewhereAddress가 있으면 이전했거나 다른 지점일 수 있다. */
public record ClosureCandidateResponse(
        Long id,
        Long restaurantId,
        String name,
        String address,
        String licenceName,
        String licenceAddress,
        LocalDate closedOn,
        String openElsewhereAddress,
        Instant detectedAt
) {
}
