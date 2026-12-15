package com.pickeat.pickeatbackend.domain.member.dto;

import static com.pickeat.pickeatbackend.domain.review.dto.ReviewImageUploadRequest.MAX_IMAGE_BYTES;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;

public record ProfileImageUploadRequest(
        @NotBlank String contentType,
        // ponytail: 프론트·앱 배포 후 contentLength를 필수로 전환한다.
        @Schema(type = "integer", format = "int64")
        @Positive @Max(MAX_IMAGE_BYTES) @Digits(integer = 7, fraction = 0) BigDecimal contentLength
) {
    public Long sizeInBytes() {
        return contentLength == null ? null : contentLength.longValueExact();
    }
}
