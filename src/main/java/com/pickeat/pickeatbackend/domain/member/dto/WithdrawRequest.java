package com.pickeat.pickeatbackend.domain.member.dto;

import jakarta.validation.constraints.NotBlank;

/** 되돌릴 수 없으므로 로그인 상태여도 비밀번호를 다시 확인한다. */
public record WithdrawRequest(@NotBlank String password) {
}
