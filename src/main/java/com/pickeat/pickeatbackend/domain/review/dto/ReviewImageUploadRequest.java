package com.pickeat.pickeatbackend.domain.review.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import tools.jackson.databind.annotation.JsonDeserialize;
import tools.jackson.databind.annotation.JsonPOJOBuilder;

@JsonDeserialize(builder = ReviewImageUploadRequest.Builder.class)
public record ReviewImageUploadRequest(
        @Size(min = 1, max = CreateReviewRequest.MAX_IMAGES) List<@NotNull @Valid Image> images,
        @Size(min = 1, max = CreateReviewRequest.MAX_IMAGES) List<@NotBlank String> contentTypes
) {
    public static final int MAX_IMAGE_BYTES = 5 * 1024 * 1024;

    @JsonIgnore
    @AssertTrue(message = "images와 contentTypes 중 하나만 보내 주세요.")
    public boolean isSingleFormat() {
        return (images != null) != (contentTypes != null);
    }

    public List<Image> uploadImages() {
        if (images != null) {
            return images;
        }
        // ponytail: 프론트·앱 배포 후 contentLength를 필수로 전환하고 contentTypes를 제거한다.
        return contentTypes.stream().map(contentType -> new Image(contentType, null)).toList();
    }

    public record Image(
            @NotBlank String contentType,
            // 바이트 수를 정수로 변환하기 전에 소수점과 범위를 검증한다.
            @Schema(type = "integer", format = "int64")
            @NotNull @Positive @Max(MAX_IMAGE_BYTES) @Digits(integer = 7, fraction = 0) BigDecimal contentLength
    ) {
        public Long sizeInBytes() {
            return contentLength == null ? null : contentLength.longValueExact();
        }
    }

    // 본문에 적은 null은 거부하고 생략한 필드만 null로 남긴다.
    @JsonPOJOBuilder(withPrefix = "")
    static class Builder {
        private List<Image> images;
        private List<String> contentTypes;

        @JsonSetter(nulls = Nulls.FAIL)
        public Builder images(List<Image> images) {
            this.images = images;
            return this;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public Builder contentTypes(List<String> contentTypes) {
            this.contentTypes = contentTypes;
            return this;
        }

        public ReviewImageUploadRequest build() {
            return new ReviewImageUploadRequest(images, contentTypes);
        }
    }
}
