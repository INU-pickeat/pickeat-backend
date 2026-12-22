package com.pickeat.pickeatbackend.domain.review.entity;

public enum ReviewReportReason {
    ABUSE,
    SEXUAL,
    SPAM,
    FALSE_INFO,
    PRIVACY,
    // 작성자의 닉네임이나 프로필 사진이 문제일 때
    PROFILE,
    OTHER
}
