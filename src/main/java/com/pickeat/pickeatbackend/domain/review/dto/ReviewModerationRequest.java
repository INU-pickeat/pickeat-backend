package com.pickeat.pickeatbackend.domain.review.dto;

import jakarta.validation.constraints.NotNull;

public record ReviewModerationRequest(@NotNull Action action) {

    /** HIDE는 숨기기, DISMISS는 신고만 문제 없음으로 처리, RESTORE는 숨긴 후기를 다시 보이기. */
    public enum Action { HIDE, DISMISS, RESTORE }
}
