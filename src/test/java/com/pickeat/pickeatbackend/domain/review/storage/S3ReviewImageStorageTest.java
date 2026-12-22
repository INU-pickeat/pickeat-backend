package com.pickeat.pickeatbackend.domain.review.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.pickeat.pickeatbackend.domain.review.exception.ReviewErrorCode;
import com.pickeat.pickeatbackend.global.exception.BusinessException;
import java.net.URI;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectsRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectsResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.S3Error;
import software.amazon.awssdk.services.s3.model.S3Object;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

class S3ReviewImageStorageTest {

    @Test
    @DisplayName("버킷이 설정되지 않으면 업로드 URL 발급을 거부하고 어떤 URL도 본인 이미지로 인정하지 않는다")
    void rejectsEverythingWhenBucketIsNotConfigured() {
        S3ReviewImageStorage storage = new S3ReviewImageStorage("", "ap-northeast-2", "");

        assertThatThrownBy(() -> storage.createUpload(1L, "image/jpeg", null))
                .isInstanceOf(BusinessException.class)
                .hasMessage(ReviewErrorCode.IMAGE_STORAGE_NOT_CONFIGURED.getMessage());
        assertThat(storage.isUploadedBy(1L, "https://example.com/reviews/1/a.jpg")).isFalse();
        assertThatThrownBy(() -> storage.createProfileUpload(1L, "image/jpeg", null))
                .isInstanceOf(BusinessException.class)
                .hasMessage(ReviewErrorCode.IMAGE_STORAGE_NOT_CONFIGURED.getMessage());
    }

    @Test
    @DisplayName("JPEG·PNG·WebP가 아닌 형식은 서명 전에 거부한다")
    void rejectsUnsupportedContentType() {
        S3ReviewImageStorage storage = new S3ReviewImageStorage("pickeat-reviews", "ap-northeast-2", "");

        assertThatThrownBy(() -> storage.createUpload(1L, "image/gif", null))
                .isInstanceOf(BusinessException.class)
                .hasMessage(ReviewErrorCode.UNSUPPORTED_IMAGE_TYPE.getMessage());
        assertThatThrownBy(() -> storage.createUpload(1L, null, null))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> storage.createProfileUpload(1L, "image/gif", null))
                .isInstanceOf(BusinessException.class)
                .hasMessage(ReviewErrorCode.UNSUPPORTED_IMAGE_TYPE.getMessage());
    }

    @Test
    @DisplayName("후기·프로필 이미지에서 크기를 제공하면 Content-Length를 서명한다")
    void signsContentLengthWhenProvided() {
        S3ReviewImageStorage storage = new S3ReviewImageStorage("pickeat-test", "ap-northeast-2", "");
        try (S3Presigner presigner = S3Presigner.builder()
                .region(Region.AP_NORTHEAST_2)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test-key", "test-secret")))
                .build()) {
            ReflectionTestUtils.setField(storage, "presigner", presigner);

            String reviewQuery = URI.create(storage.createUpload(1L, "image/jpeg", 482113L).uploadUrl()).getQuery();
            String profileQuery = URI.create(storage.createProfileUpload(1L, "image/png", 5242880L).uploadUrl()).getQuery();
            String legacyQuery = URI.create(storage.createUpload(1L, "image/jpeg", null).uploadUrl()).getQuery();

            assertThat(reviewQuery).contains("X-Amz-SignedHeaders=content-length;content-type;host");
            assertThat(profileQuery).contains("X-Amz-SignedHeaders=content-length;content-type;host");
            assertThat(legacyQuery).contains("X-Amz-SignedHeaders=content-type;host").doesNotContain("content-length");
        }
    }

    @Test
    @DisplayName("본인 경로(reviews/{memberId}/) 아래의 URL만 본인 이미지로 인정한다")
    void acceptsOnlyOwnPrefix() {
        S3ReviewImageStorage storage =
                new S3ReviewImageStorage("pickeat-reviews", "ap-northeast-2", "https://img.pickeat.kr/");

        assertThat(storage.isUploadedBy(1L, "https://img.pickeat.kr/reviews/1/a.jpg")).isTrue();
        assertThat(storage.isUploadedBy(1L, "https://img.pickeat.kr/reviews/2/a.jpg")).isFalse();
        assertThat(storage.isUploadedBy(1L, "https://img.pickeat.kr/reviews/12/a.jpg")).isFalse();
        assertThat(storage.isUploadedBy(1L, "https://evil.example.com/reviews/1/a.jpg")).isFalse();
        assertThat(storage.isUploadedBy(1L, "https://img.pickeat.kr/reviews/1/")).isFalse();
        assertThat(storage.isUploadedBy(1L, null)).isFalse();
        // 프로필 이미지 경로는 후기 이미지로 붙일 수 없다
        assertThat(storage.isUploadedBy(1L, "https://img.pickeat.kr/profiles/1/a.jpg")).isFalse();
    }

    @Test
    @DisplayName("제공 주소를 지정하지 않으면 S3 버킷 주소를 기준으로 삼는다")
    void defaultsPublicBaseUrlToBucketAddress() {
        S3ReviewImageStorage storage = new S3ReviewImageStorage("pickeat-reviews", "ap-northeast-2", "");

        assertThat(storage.isUploadedBy(
                7L, "https://pickeat-reviews.s3.ap-northeast-2.amazonaws.com/reviews/7/a.png")).isTrue();
    }

    @Test
    @DisplayName("회원의 후기·프로필 경로를 다음 쪽까지 모두 지우고 일부라도 실패하면 알린다")
    void deletesEveryObjectOfMember() {
        S3ReviewImageStorage storage = new S3ReviewImageStorage("pickeat-test", "ap-northeast-2", "");
        S3Client client = mock(S3Client.class, Answers.CALLS_REAL_METHODS);
        ReflectionTestUtils.setField(storage, "client", client);
        doReturn(page("reviews/7/a.jpg", "next"), page("reviews/7/thumbnails/a.jpg", null), page("profiles/7/p.png", null))
                .when(client).listObjectsV2(any(ListObjectsV2Request.class));
        doReturn(DeleteObjectsResponse.builder().build()).when(client).deleteObjects(any(DeleteObjectsRequest.class));

        storage.deleteAll(7L);

        ArgumentCaptor<ListObjectsV2Request> lists = ArgumentCaptor.forClass(ListObjectsV2Request.class);
        verify(client, times(3)).listObjectsV2(lists.capture());
        assertThat(lists.getAllValues()).extracting(ListObjectsV2Request::prefix)
                .containsExactly("reviews/7/", "reviews/7/", "profiles/7/");
        assertThat(lists.getAllValues().get(1).continuationToken()).isEqualTo("next");
        ArgumentCaptor<DeleteObjectsRequest> deletes = ArgumentCaptor.forClass(DeleteObjectsRequest.class);
        verify(client, times(3)).deleteObjects(deletes.capture());
        assertThat(deletes.getAllValues()).extracting(request -> request.delete().objects().getFirst().key())
                .containsExactly("reviews/7/a.jpg", "reviews/7/thumbnails/a.jpg", "profiles/7/p.png");

        doReturn(page("reviews/7/a.jpg", null)).when(client).listObjectsV2(any(ListObjectsV2Request.class));
        doReturn(DeleteObjectsResponse.builder().errors(S3Error.builder().key("reviews/7/a.jpg").build()).build())
                .when(client).deleteObjects(any(DeleteObjectsRequest.class));
        assertThatThrownBy(() -> storage.deleteAll(7L)).isInstanceOf(IllegalStateException.class);
    }

    private static ListObjectsV2Response page(String key, String nextToken) {
        return ListObjectsV2Response.builder()
                .contents(S3Object.builder().key(key).build()).nextContinuationToken(nextToken).build();
    }
}
