package com.pickeat.pickeatbackend.domain.review.repository;

public record ReviewLikeStats(Long reviewId, long likeCount, boolean likedByMe) {
}
