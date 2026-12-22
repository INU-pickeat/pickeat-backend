package com.pickeat.pickeatbackend.domain.restaurant.exception;

import com.pickeat.pickeatbackend.global.exception.BaseErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum RestaurantErrorCode implements BaseErrorCode {

    RESTAURANT_NOT_FOUND("RESTAURANT_001", "존재하지 않는 식당입니다.", HttpStatus.NOT_FOUND),
    PHOTO_NOT_FOUND("RESTAURANT_002", "식당 사진이 없습니다.", HttpStatus.NOT_FOUND),
    REPORT_ALREADY_PENDING("RESTAURANT_003", "이미 신고한 식당입니다. 확인 중이에요.", HttpStatus.CONFLICT),
    CLOSURE_CANDIDATE_NOT_FOUND("RESTAURANT_004", "확인할 폐업 의심 항목이 없습니다.", HttpStatus.NOT_FOUND);

    private final String code;
    private final String message;
    private final HttpStatus status;
}
