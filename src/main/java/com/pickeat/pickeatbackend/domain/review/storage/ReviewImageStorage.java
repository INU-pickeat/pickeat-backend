package com.pickeat.pickeatbackend.domain.review.storage;

import java.time.Instant;

public interface ReviewImageStorage {

    // 클라이언트가 이미지를 직접 올릴 수 있는 임시 URL을 만든다.
    PresignedUpload createUpload(Long memberId, String contentType, Long contentLength);

    // 프로필 이미지도 같은 버킷의 profiles/{memberId}/ 아래에 같은 방식으로 올린다.
    PresignedUpload createProfileUpload(Long memberId, String contentType, Long contentLength);

    // 이 저장소에 해당 사용자가 올린 이미지의 URL인지 확인한다. 남의 이미지나 외부 URL을 후기에 붙이는 것을 막는다.
    boolean isUploadedBy(Long memberId, String imageUrl);

    // 이 회원이 올린 후기·프로필 이미지를 모두 지운다. 후기에 붙이지 않고 올리기만 한 파일도 포함한다.
    void deleteAll(Long memberId);

    record PresignedUpload(String uploadUrl, String imageUrl, Instant expiresAt) {
    }
}
