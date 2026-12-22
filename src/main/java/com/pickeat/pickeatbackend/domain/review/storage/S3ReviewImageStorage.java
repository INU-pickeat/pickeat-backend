package com.pickeat.pickeatbackend.domain.review.storage;

import com.pickeat.pickeatbackend.domain.review.exception.ReviewErrorCode;
import com.pickeat.pickeatbackend.global.exception.BusinessException;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Object;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

// 후기 이미지는 클라이언트가 S3 presigned URL로 직접 올리고, 서버는 URL만 저장한다.
// 버킷이 설정되지 않은 환경(로컬·테스트, 버킷 생성 전 운영)에서도 애플리케이션은 정상 기동하며,
// 업로드 URL 발급만 REVIEW_006으로 거부한다.
@Component
public class S3ReviewImageStorage implements ReviewImageStorage {

    private static final Duration UPLOAD_URL_VALIDITY = Duration.ofMinutes(10);
    private static final String KEY_PREFIX = "reviews/";
    private static final String PROFILE_KEY_PREFIX = "profiles/";
    private static final Map<String, String> EXTENSIONS = Map.of(
            "image/jpeg", "jpg",
            "image/png", "png",
            "image/webp", "webp"
    );

    private final String bucket;
    private final String region;
    private final String publicBaseUrl;
    private S3Presigner presigner;
    private S3Client client;

    public S3ReviewImageStorage(
            @Value("${storage.s3.bucket:}") String bucket,
            @Value("${storage.s3.region:ap-northeast-2}") String region,
            @Value("${storage.public-base-url:}") String publicBaseUrl
    ) {
        this.bucket = bucket == null ? "" : bucket.strip();
        this.region = region == null || region.isBlank() ? "ap-northeast-2" : region.strip();
        this.publicBaseUrl = resolvePublicBaseUrl(publicBaseUrl, this.bucket, this.region);
    }

    @Override
    public PresignedUpload createUpload(Long memberId, String contentType, Long contentLength) {
        return createUpload(KEY_PREFIX, memberId, contentType, contentLength);
    }

    @Override
    public PresignedUpload createProfileUpload(Long memberId, String contentType, Long contentLength) {
        return createUpload(PROFILE_KEY_PREFIX, memberId, contentType, contentLength);
    }

    private PresignedUpload createUpload(String keyPrefix, Long memberId, String contentType, Long contentLength) {
        if (bucket.isEmpty()) {
            throw new BusinessException(ReviewErrorCode.IMAGE_STORAGE_NOT_CONFIGURED);
        }
        String normalizedContentType = contentType == null ? "" : contentType.strip().toLowerCase(Locale.ROOT);
        String extension = EXTENSIONS.get(normalizedContentType);
        if (extension == null) {
            throw new BusinessException(ReviewErrorCode.UNSUPPORTED_IMAGE_TYPE);
        }
        String key = keyPrefix + memberId + "/" + UUID.randomUUID() + "." + extension;
        PutObjectRequest putObjectRequest = PutObjectRequest.builder()
                .bucket(bucket)
                .key(key)
                .contentType(normalizedContentType)
                .contentLength(contentLength)
                .build();
        PresignedPutObjectRequest presigned = presigner().presignPutObject(PutObjectPresignRequest.builder()
                .signatureDuration(UPLOAD_URL_VALIDITY)
                .putObjectRequest(putObjectRequest)
                .build());
        return new PresignedUpload(presigned.url().toString(), publicBaseUrl + "/" + key, presigned.expiration());
    }

    @Override
    public boolean isUploadedBy(Long memberId, String imageUrl) {
        if (bucket.isEmpty() || imageUrl == null) {
            return false;
        }
        String ownPrefix = publicBaseUrl + "/" + KEY_PREFIX + memberId + "/";
        return imageUrl.startsWith(ownPrefix) && imageUrl.length() > ownPrefix.length();
    }

    @Override
    public void deleteAll(Long memberId) {
        if (bucket.isEmpty()) {
            return;
        }
        for (String prefix : List.of(KEY_PREFIX + memberId + "/", PROFILE_KEY_PREFIX + memberId + "/")) {
            String token = null;
            do {
                ListObjectsV2Response page = client().listObjectsV2(ListObjectsV2Request.builder()
                        .bucket(bucket).prefix(prefix).continuationToken(token).build());
                if (!page.contents().isEmpty()) {
                    deleteObjects(page.contents());
                }
                token = page.nextContinuationToken();
            } while (token != null);
        }
    }

    private void deleteObjects(List<S3Object> objects) {
        List<ObjectIdentifier> keys = objects.stream()
                .map(object -> ObjectIdentifier.builder().key(object.key()).build())
                .toList();
        // 일부만 실패해도 HTTP 200으로 온다.
        if (!client().deleteObjects(request -> request.bucket(bucket).delete(delete -> delete.objects(keys).quiet(true)))
                .errors().isEmpty()) {
            throw new IllegalStateException("S3 이미지 일부를 지우지 못했습니다.");
        }
    }

    private synchronized S3Client client() {
        if (client == null) {
            client = S3Client.builder().region(Region.of(region)).build();
        }
        return client;
    }

    // 자격 증명은 EC2 인스턴스 역할 등 기본 체인에서 실제 서명 시점에 읽는다. 기동 시에는 AWS에 접근하지 않는다.
    private synchronized S3Presigner presigner() {
        if (presigner == null) {
            presigner = S3Presigner.builder().region(Region.of(region)).build();
        }
        return presigner;
    }

    @PreDestroy
    synchronized void close() {
        if (presigner != null) {
            presigner.close();
        }
        if (client != null) {
            client.close();
        }
    }

    // CloudFront 도메인이 주어지면 그 주소로, 없으면 S3 가상 호스트 주소로 이미지를 제공한다.
    private static String resolvePublicBaseUrl(String configured, String bucket, String region) {
        if (configured != null && !configured.isBlank()) {
            String trimmed = configured.strip();
            return trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
        }
        return bucket.isEmpty() ? "" : "https://" + bucket + ".s3." + region + ".amazonaws.com";
    }
}
