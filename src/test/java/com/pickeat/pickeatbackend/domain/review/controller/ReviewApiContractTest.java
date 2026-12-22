package com.pickeat.pickeatbackend.domain.review.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.pickeat.pickeatbackend.domain.recommendation.entity.CompanionType;
import com.pickeat.pickeatbackend.domain.restaurant.entity.FoodCategory;
import com.pickeat.pickeatbackend.domain.review.dto.CodeLabelResponse;
import com.pickeat.pickeatbackend.domain.review.dto.CreateReviewRequest;
import com.pickeat.pickeatbackend.domain.review.dto.FeedResponse;
import com.pickeat.pickeatbackend.domain.review.dto.MyReviewsResponse;
import com.pickeat.pickeatbackend.domain.review.dto.ReviewImageUploadRequest;
import com.pickeat.pickeatbackend.domain.review.dto.ReviewImageUploadResponse;
import com.pickeat.pickeatbackend.domain.review.dto.ReviewLikeResponse;
import com.pickeat.pickeatbackend.domain.review.dto.ReviewResponse;
import com.pickeat.pickeatbackend.domain.review.dto.ReviewSummaryResponse;
import com.pickeat.pickeatbackend.domain.review.dto.UpdateReviewRequest;
import com.pickeat.pickeatbackend.domain.review.entity.ReviewKeyword;
import com.pickeat.pickeatbackend.domain.review.entity.ReviewVisibility;
import com.pickeat.pickeatbackend.domain.review.exception.ReviewErrorCode;
import com.pickeat.pickeatbackend.domain.review.service.ReviewFeedService;
import com.pickeat.pickeatbackend.domain.review.service.ReviewLikeService;
import com.pickeat.pickeatbackend.domain.review.service.ReviewModerationService;
import com.pickeat.pickeatbackend.domain.review.service.ReviewService;
import com.pickeat.pickeatbackend.domain.review.service.ReviewSummaryService;
import com.pickeat.pickeatbackend.global.exception.BusinessException;
import com.pickeat.pickeatbackend.global.security.jwt.JwtTokenProvider;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class ReviewApiContractTest {

    private static final Long MEMBER_ID = 1L;
    private static final Long REVIEW_ID = 100L;
    private static final Instant CREATED_AT = Instant.parse("2026-10-04T03:00:00Z");
    private static final String IMAGE_URL = "https://img.pickeat.kr/reviews/1/a.jpg";
    private static final String SIX_IMAGE_URLS = IntStream.rangeClosed(1, 6)
            .mapToObj(i -> "\"https://img.pickeat.kr/reviews/1/%d.jpg\"".formatted(i))
            .collect(Collectors.joining(", ", "[", "]"));

    @Autowired MockMvc mockMvc;
    @Autowired JwtTokenProvider jwtTokenProvider;
    @MockitoBean ReviewService reviewService;
    @MockitoBean ReviewLikeService reviewLikeService;
    @MockitoBean ReviewModerationService reviewModerationService;
    @MockitoBean ReviewFeedService reviewFeedService;
    @MockitoBean ReviewSummaryService reviewSummaryService;

    private static final List<CodeLabelResponse> KEYWORDS = List.of(
            new CodeLabelResponse("TASTY", "음식이 맛있어요"), new CodeLabelResponse("CLEAN", "매장이 청결해요"));
    private static final CodeLabelResponse SPEND = new CodeLabelResponse("FROM_10000_TO_20000", "1~2만원");

    private String authorizationHeader;
    private ReviewResponse reviewResponse;

    @BeforeEach
    void setUp() {
        authorizationHeader = "Bearer " + jwtTokenProvider.createAccessToken(MEMBER_ID);
        reviewResponse = new ReviewResponse(
                REVIEW_ID, 30L, 10L, "테스트 식당", MEMBER_ID, "양고기가 부드러워요", FoodCategory.JAPANESE,
                CompanionType.FAMILY, ReviewVisibility.PUBLIC, List.of(IMAGE_URL), KEYWORDS, SPEND, 0, false,
                CREATED_AT, CREATED_AT);
    }

    @Test
    @DisplayName("후기 API는 인증이 필요하다")
    void requiresAuthentication() throws Exception {
        mockMvc.perform(post("/api/v1/reviews")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validCreateRequest()))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/feed")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/reviews/{reviewId}/likes", REVIEW_ID)).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("후기 작성 API는 201과 작성된 후기를 반환한다")
    void createsReviewWithDocumentedContract() throws Exception {
        when(reviewService.create(any(CreateReviewRequest.class), eq(MEMBER_ID))).thenReturn(reviewResponse);

        mockMvc.perform(post("/api/v1/reviews")
                        .header("Authorization", authorizationHeader)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validCreateRequest()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.reviewId").value(REVIEW_ID))
                .andExpect(jsonPath("$.pickId").value(30))
                .andExpect(jsonPath("$.restaurantId").value(10))
                .andExpect(jsonPath("$.restaurantName").value("테스트 식당"))
                .andExpect(jsonPath("$.content").value("양고기가 부드러워요"))
                .andExpect(jsonPath("$.foodCategory").value("JAPANESE"))
                .andExpect(jsonPath("$.companionType").value("FAMILY"))
                .andExpect(jsonPath("$.visibility").value("PUBLIC"))
                .andExpect(jsonPath("$.imageUrls[0]").value(IMAGE_URL))
                .andExpect(jsonPath("$.keywords.length()").value(2))
                .andExpect(jsonPath("$.keywords[0].code").value("TASTY"))
                .andExpect(jsonPath("$.keywords[0].label").value("음식이 맛있어요"))
                .andExpect(jsonPath("$.spendPerPerson.code").value("FROM_10000_TO_20000"))
                .andExpect(jsonPath("$.spendPerPerson.label").value("1~2만원"))
                .andExpect(jsonPath("$.likeCount").value(0))
                .andExpect(jsonPath("$.likedByMe").value(false))
                .andExpect(jsonPath("$.createdAt").value("2026-10-04T03:00:00Z"));
    }

    @Test
    @DisplayName("본문이 1000자를 넘거나 필수 값이 없는 후기 작성 요청은 공통 입력 오류를 반환한다")
    void rejectsInvalidCreateRequest() throws Exception {
        mockMvc.perform(post("/api/v1/reviews")
                        .header("Authorization", authorizationHeader)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "pickId": 30,
                                  "content": "%s",
                                  "foodCategory": "JAPANESE",
                                  "companionType": "FAMILY",
                                  "visibility": "PUBLIC",
                                  "imageUrls": ["https://img.pickeat.kr/reviews/1/a.jpg"],
                                  "keywords": ["TASTY"]
                                }
                                """.formatted("가".repeat(1001))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("GLOBAL_001"));

        mockMvc.perform(post("/api/v1/reviews")
                        .header("Authorization", authorizationHeader)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pickId\": 30, \"content\": \"맛있어요\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("GLOBAL_001"));

        verify(reviewService, never()).create(any(), any());
    }

    @Test
    @DisplayName("후기 이미지는 다섯 장까지만 받는다")
    void rejectsMoreThanFiveImages() throws Exception {
        mockMvc.perform(post("/api/v1/reviews")
                        .header("Authorization", authorizationHeader)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "pickId": 30,
                                  "content": "맛있어요",
                                  "foodCategory": "JAPANESE",
                                  "companionType": "FAMILY",
                                  "visibility": "PUBLIC",
                                  "imageUrls": %s
                                }
                                """.formatted(SIX_IMAGE_URLS)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("GLOBAL_001"));

        mockMvc.perform(post("/api/v1/reviews/images/upload-urls")
                        .header("Authorization", authorizationHeader)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"contentTypes\": [\"image/jpeg\", \"image/jpeg\", \"image/jpeg\", \"image/jpeg\", \"image/jpeg\", \"image/png\"]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("GLOBAL_001"));

        verify(reviewService, never()).create(any(), any());
        verify(reviewService, never()).createImageUploads(any(), any());
    }

    @Test
    @DisplayName("사진이 누락·null·빈 배열이면 공통 검증을 통과해 서비스에서 REVIEW_008로 거부된다")
    void rejectsReviewWithoutImages() throws Exception {
        when(reviewService.create(any(CreateReviewRequest.class), eq(MEMBER_ID)))
                .thenThrow(new BusinessException(ReviewErrorCode.IMAGE_REQUIRED));
        String base = """
                "pickId": 30, "content": "맛있어요", "foodCategory": "JAPANESE",
                "companionType": "FAMILY", "visibility": "PUBLIC"
                """;

        for (String body : List.of("{" + base + "}", "{" + base + ", \"imageUrls\": null}", "{" + base + ", \"imageUrls\": []}")) {
            mockMvc.perform(post("/api/v1/reviews")
                            .header("Authorization", authorizationHeader)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("REVIEW_008"));
        }

        org.mockito.ArgumentCaptor<CreateReviewRequest> captor =
                org.mockito.ArgumentCaptor.forClass(CreateReviewRequest.class);
        verify(reviewService, org.mockito.Mockito.times(3)).create(captor.capture(), eq(MEMBER_ID));
        assertThat(captor.getAllValues()).allSatisfy(request -> assertThat(request.imageUrls()).isEmpty());
    }

    @Test
    @DisplayName("빈 문자열·공백 이미지 URL은 공통 입력 오류다")
    void rejectsBlankImageUrl() throws Exception {
        mockMvc.perform(post("/api/v1/reviews")
                        .header("Authorization", authorizationHeader)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "pickId": 30, "content": "맛있어요", "foodCategory": "JAPANESE",
                                  "companionType": "FAMILY", "visibility": "PUBLIC", "imageUrls": ["", "   "]
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("GLOBAL_001"));

        verify(reviewService, never()).create(any(), any());
    }

    @Test
    @DisplayName("이미 후기가 있는 Pick이면 REVIEW_002 충돌을 반환한다")
    void returnsConflictForDuplicateReview() throws Exception {
        when(reviewService.create(any(CreateReviewRequest.class), eq(MEMBER_ID)))
                .thenThrow(new BusinessException(ReviewErrorCode.REVIEW_ALREADY_EXISTS));

        mockMvc.perform(post("/api/v1/reviews")
                        .header("Authorization", authorizationHeader)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validCreateRequest()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REVIEW_002"));
    }

    @Test
    @DisplayName("후기 조회·수정·삭제 API는 문서화된 계약을 따른다")
    void getsUpdatesAndDeletesReview() throws Exception {
        when(reviewService.get(REVIEW_ID, MEMBER_ID)).thenReturn(reviewResponse);
        when(reviewService.update(eq(REVIEW_ID), any(UpdateReviewRequest.class), eq(MEMBER_ID)))
                .thenReturn(reviewResponse);

        mockMvc.perform(get("/api/v1/reviews/{reviewId}", REVIEW_ID).header("Authorization", authorizationHeader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewId").value(REVIEW_ID));

        mockMvc.perform(patch("/api/v1/reviews/{reviewId}", REVIEW_ID)
                        .header("Authorization", authorizationHeader)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"visibility\": \"PRIVATE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewId").value(REVIEW_ID));

        mockMvc.perform(delete("/api/v1/reviews/{reviewId}", REVIEW_ID).header("Authorization", authorizationHeader))
                .andExpect(status().isNoContent());
        verify(reviewService).delete(REVIEW_ID, MEMBER_ID);
    }

    @Test
    @DisplayName("수정 요청은 빈 문자열 본문(본문 지우기)과 키워드·1인당 지출을 받는다")
    void acceptsEmptyContentKeywordsAndSpendOnUpdate() throws Exception {
        when(reviewService.update(eq(REVIEW_ID), any(UpdateReviewRequest.class), eq(MEMBER_ID)))
                .thenReturn(reviewResponse);

        mockMvc.perform(patch("/api/v1/reviews/{reviewId}", REVIEW_ID)
                        .header("Authorization", authorizationHeader)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"content": "", "keywords": ["CLEAN", "TASTY", "CLEAN"], "spendPerPerson": "OVER_30000"}
                                """))
                .andExpect(status().isOk());

        org.mockito.ArgumentCaptor<UpdateReviewRequest> captor =
                org.mockito.ArgumentCaptor.forClass(UpdateReviewRequest.class);
        verify(reviewService).update(eq(REVIEW_ID), captor.capture(), eq(MEMBER_ID));
        assertThat(captor.getValue().content()).isEmpty();
        assertThat(captor.getValue().keywords()).containsExactlyInAnyOrder(ReviewKeyword.CLEAN, ReviewKeyword.TASTY);
        assertThat(captor.getValue().spendPerPerson())
                .isEqualTo(com.pickeat.pickeatbackend.domain.review.entity.SpendPerPerson.OVER_30000);
    }

    @Test
    @DisplayName("키워드가 5개를 넘거나 정의되지 않은 값이면 공통 입력 오류다")
    void rejectsTooManyOrUnknownKeywords() throws Exception {
        String six = "[\"TASTY\", \"CLEAN\", \"GOOD_VALUE\", \"KIND_SERVICE\", \"QUICK_SERVING\", \"DOG_FRIENDLY\"]";
        for (String keywords : List.of(six, "[\"SPICY\"]")) {
            mockMvc.perform(post("/api/v1/reviews")
                            .header("Authorization", authorizationHeader)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(createRequestWithKeywords(keywords)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("GLOBAL_001"));
            mockMvc.perform(patch("/api/v1/reviews/{reviewId}", REVIEW_ID)
                            .header("Authorization", authorizationHeader)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"keywords\": " + keywords + "}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("GLOBAL_001"));
        }

        verify(reviewService, never()).create(any(), any());
        verify(reviewService, never()).update(any(), any(), any());
    }

    @Test
    @DisplayName("키워드가 누락·null·빈 배열이어도 공통 검증을 통과하고, 서비스가 REVIEW_009를 던지면 그대로 응답한다")
    void rejectsReviewWithoutKeywords() throws Exception {
        when(reviewService.create(any(CreateReviewRequest.class), eq(MEMBER_ID)))
                .thenThrow(new BusinessException(ReviewErrorCode.KEYWORD_REQUIRED));

        for (String keywords : java.util.Arrays.asList(null, "null", "[]")) {
            mockMvc.perform(post("/api/v1/reviews")
                            .header("Authorization", authorizationHeader)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(createRequestWithKeywords(keywords)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("REVIEW_009"))
                    .andExpect(jsonPath("$.message").value("좋았던 점을 1개 이상 골라 주세요."));
        }

        org.mockito.ArgumentCaptor<CreateReviewRequest> captor =
                org.mockito.ArgumentCaptor.forClass(CreateReviewRequest.class);
        verify(reviewService, org.mockito.Mockito.times(3)).create(captor.capture(), eq(MEMBER_ID));
        assertThat(captor.getAllValues()).allSatisfy(request -> assertThat(request.keywords()).isEmpty());
    }

    @Test
    @DisplayName("본문 없이 쓸 수 있고, 중복 키워드는 하나로 합쳐 서비스에 넘긴다")
    void acceptsReviewWithoutContentAndDeduplicatesKeywords() throws Exception {
        when(reviewService.create(any(CreateReviewRequest.class), eq(MEMBER_ID))).thenReturn(reviewResponse);

        mockMvc.perform(post("/api/v1/reviews")
                        .header("Authorization", authorizationHeader)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "pickId": 30, "foodCategory": "JAPANESE", "companionType": "FAMILY",
                                  "visibility": "PUBLIC", "imageUrls": ["https://img.pickeat.kr/reviews/1/a.jpg"],
                                  "keywords": ["TASTY", "TASTY", "CLEAN", "CLEAN", "GOOD_VALUE", "KIND_SERVICE"],
                                  "spendPerPerson": "UNDER_10000"
                                }
                                """))
                .andExpect(status().isCreated());

        org.mockito.ArgumentCaptor<CreateReviewRequest> captor =
                org.mockito.ArgumentCaptor.forClass(CreateReviewRequest.class);
        verify(reviewService).create(captor.capture(), eq(MEMBER_ID));
        assertThat(captor.getValue().content()).isNull();
        assertThat(captor.getValue().keywords()).containsExactlyInAnyOrder(
                ReviewKeyword.TASTY, ReviewKeyword.CLEAN, ReviewKeyword.GOOD_VALUE, ReviewKeyword.KIND_SERVICE);
        assertThat(captor.getValue().spendPerPerson())
                .isEqualTo(com.pickeat.pickeatbackend.domain.review.entity.SpendPerPerson.UNDER_10000);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"contentTypes\":[\"image/jpeg\"]}",
            "{\"images\":[{\"contentType\":\"image/jpeg\",\"contentLength\":5242880}]}"
    })
    @DisplayName("후기 이미지의 새 형식과 기존 형식에 같은 응답을 반환한다")
    void createsImageUploadUrls(String requestBody) throws Exception {
        ReviewImageUploadResponse response = new ReviewImageUploadResponse(List.of(
                new ReviewImageUploadResponse.Upload(
                        "https://s3.example.com/upload", IMAGE_URL, "image/jpeg", Instant.parse("2026-10-04T03:10:00Z"))));
        when(reviewService.createImageUploads(any(ReviewImageUploadRequest.class), eq(MEMBER_ID)))
                .thenReturn(response);

        mockMvc.perform(post("/api/v1/reviews/images/upload-urls")
                        .header("Authorization", authorizationHeader)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.uploads[0].uploadUrl").value("https://s3.example.com/upload"))
                .andExpect(jsonPath("$.uploads[0].imageUrl").value(IMAGE_URL))
                .andExpect(jsonPath("$.uploads[0].contentType").value("image/jpeg"))
                .andExpect(jsonPath("$.uploads[0].expiresAt").value("2026-10-04T03:10:00Z"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{}",
            "{\"images\":[{\"contentType\":\"image/jpeg\",\"contentLength\":1}],\"contentTypes\":[\"image/jpeg\"]}",
            "{\"images\":null,\"contentTypes\":[\"image/jpeg\"]}",
            "{\"images\":[]}",
            "{\"contentTypes\":[]}",
            "{\"images\":[null]}",
            "{\"images\":[{\"contentType\":\"image/jpeg\"}]}",
            "{\"images\":[{\"contentType\":\"image/jpeg\",\"contentLength\":5242881}]}",
            "{\"images\":[{\"contentType\":\"image/jpeg\",\"contentLength\":5242880.1}]}",
            "{\"images\":[{\"contentType\":\"image/jpeg\",\"contentLength\":0}]}",
            "{\"images\":[{\"contentType\":\"image/jpeg\",\"contentLength\":-1}]}"
    })
    @DisplayName("후기 이미지 업로드 요청의 형식과 크기를 검증한다")
    void rejectsInvalidUploadRequest(String requestBody) throws Exception {
        mockMvc.perform(post("/api/v1/reviews/images/upload-urls")
                        .header("Authorization", authorizationHeader)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("GLOBAL_001"));

        verify(reviewService, never()).createImageUploads(any(), any());
    }

    @Test
    @DisplayName("새 후기 이미지 업로드 형식도 다섯 장까지만 받는다")
    void rejectsMoreThanFiveUploadImages() throws Exception {
        String image = "{\"contentType\":\"image/jpeg\",\"contentLength\":1}";
        String requestBody = "{\"images\":[" + String.join(",", Collections.nCopies(6, image)) + "]}";

        mockMvc.perform(post("/api/v1/reviews/images/upload-urls")
                        .header("Authorization", authorizationHeader)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("GLOBAL_001"));

        verify(reviewService, never()).createImageUploads(any(), any());
    }

    @Test
    @DisplayName("이미지 저장소가 준비되지 않았으면 REVIEW_006과 503을 반환한다")
    void returnsServiceUnavailableWhenStorageIsNotConfigured() throws Exception {
        when(reviewService.createImageUploads(any(ReviewImageUploadRequest.class), eq(MEMBER_ID)))
                .thenThrow(new BusinessException(ReviewErrorCode.IMAGE_STORAGE_NOT_CONFIGURED));

        mockMvc.perform(post("/api/v1/reviews/images/upload-urls")
                        .header("Authorization", authorizationHeader)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"contentTypes\": [\"image/jpeg\"]}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("REVIEW_006"));
    }

    @Test
    @DisplayName("공개 피드 API는 후기 목록과 다음 커서를 반환한다")
    void getsPublicFeed() throws Exception {
        FeedResponse response = new FeedResponse(List.of(new FeedResponse.Item(
                REVIEW_ID, 10L, "테스트 식당", 7L, "작성자", null, "양고기가 부드러워요", FoodCategory.JAPANESE,
                CompanionType.FAMILY, List.of(IMAGE_URL), KEYWORDS, null, IMAGE_URL, 12, true, CREATED_AT)), 100L);
        when(reviewFeedService.getFeed(MEMBER_ID, 150L, 10)).thenReturn(response);

        mockMvc.perform(get("/api/v1/feed")
                        .header("Authorization", authorizationHeader)
                        .param("cursor", "150")
                        .param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].reviewId").value(REVIEW_ID))
                .andExpect(jsonPath("$.items[0].restaurantId").value(10))
                .andExpect(jsonPath("$.items[0].restaurantName").value("테스트 식당"))
                .andExpect(jsonPath("$.items[0].authorId").value(7))
                .andExpect(jsonPath("$.items[0].authorNickname").value("작성자"))
                .andExpect(jsonPath("$.items[0].content").value("양고기가 부드러워요"))
                .andExpect(jsonPath("$.items[0].imageUrls[0]").value(IMAGE_URL))
                .andExpect(jsonPath("$.items[0].keywords[1].code").value("CLEAN"))
                .andExpect(jsonPath("$.items[0].keywords[1].label").value("매장이 청결해요"))
                .andExpect(jsonPath("$.items[0].spendPerPerson").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.items[0].thumbnailUrl").value(IMAGE_URL))
                .andExpect(jsonPath("$.items[0].likeCount").value(12))
                .andExpect(jsonPath("$.items[0].likedByMe").value(true))
                .andExpect(jsonPath("$.nextCursor").value(100));
    }

    @Test
    @DisplayName("나의 기록 API는 Pick 선택 시각과 공개 여부를 포함한 후기 목록을 반환한다")
    void getsMyReviews() throws Exception {
        MyReviewsResponse response = new MyReviewsResponse(List.of(new MyReviewsResponse.Item(
                REVIEW_ID, 30L, 10L, "테스트 식당", "양고기가 부드러워요", FoodCategory.JAPANESE,
                CompanionType.FAMILY, ReviewVisibility.PRIVATE, List.of(IMAGE_URL), KEYWORDS, SPEND, CREATED_AT,
                CREATED_AT, CREATED_AT)));
        when(reviewService.getMine(MEMBER_ID, com.pickeat.pickeatbackend.domain.pick.dto.PickPeriod.WEEK))
                .thenReturn(response);

        mockMvc.perform(get("/api/v1/me/reviews")
                        .header("Authorization", authorizationHeader)
                        .param("period", "week"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviews[0].reviewId").value(REVIEW_ID))
                .andExpect(jsonPath("$.reviews[0].pickId").value(30))
                .andExpect(jsonPath("$.reviews[0].visibility").value("PRIVATE"))
                .andExpect(jsonPath("$.reviews[0].selectedAt").value("2026-10-04T03:00:00Z"))
                .andExpect(jsonPath("$.reviews[0].keywords[0].code").value("TASTY"))
                .andExpect(jsonPath("$.reviews[0].spendPerPerson.label").value("1~2만원"));
    }

    @Test
    @DisplayName("공개 피드는 커서 없이 호출하면 첫 페이지를 기본 크기 20으로 조회한다")
    void getsFirstFeedPageWithDefaults() throws Exception {
        when(reviewFeedService.getFeed(MEMBER_ID, null, 20)).thenReturn(new FeedResponse(List.of(), null));

        mockMvc.perform(get("/api/v1/feed").header("Authorization", authorizationHeader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0))
                .andExpect(jsonPath("$.nextCursor").doesNotExist());
    }

    @Test
    @DisplayName("좋아요·좋아요 취소 API는 현재 상태와 좋아요 수를 반환한다")
    void likesAndUnlikesReview() throws Exception {
        when(reviewLikeService.like(REVIEW_ID, MEMBER_ID)).thenReturn(new ReviewLikeResponse(REVIEW_ID, true, 13));
        when(reviewLikeService.unlike(REVIEW_ID, MEMBER_ID)).thenReturn(new ReviewLikeResponse(REVIEW_ID, false, 12));

        mockMvc.perform(post("/api/v1/reviews/{reviewId}/likes", REVIEW_ID).header("Authorization", authorizationHeader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewId").value(REVIEW_ID))
                .andExpect(jsonPath("$.liked").value(true))
                .andExpect(jsonPath("$.likeCount").value(13));

        mockMvc.perform(delete("/api/v1/reviews/{reviewId}/likes", REVIEW_ID)
                        .header("Authorization", authorizationHeader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.liked").value(false))
                .andExpect(jsonPath("$.likeCount").value(12));
    }

    @Test
    @DisplayName("비공개 후기에 좋아요를 누르면 REVIEW_003 충돌을 반환한다")
    void rejectsLikeOnPrivateReview() throws Exception {
        when(reviewLikeService.like(REVIEW_ID, MEMBER_ID))
                .thenThrow(new BusinessException(ReviewErrorCode.REVIEW_NOT_PUBLIC));

        mockMvc.perform(post("/api/v1/reviews/{reviewId}/likes", REVIEW_ID).header("Authorization", authorizationHeader))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REVIEW_003"));
    }

    @Test
    @DisplayName("식당별 후기 요약 API는 인증 없이 후기 수와 한줄평을 반환한다")
    void getsReviewSummaryWithoutAuthentication() throws Exception {
        when(reviewSummaryService.getSummary(10L, null))
                .thenReturn(new ReviewSummaryResponse(10L, 3, "양고기가 부드러워요", REVIEW_ID, List.of(
                        new ReviewSummaryResponse.KeywordCount("TASTY", "음식이 맛있어요", 3))));

        mockMvc.perform(get("/api/v1/restaurants/{restaurantId}/review-summary", 10L))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.restaurantId").value(10))
                .andExpect(jsonPath("$.reviewCount").value(3))
                .andExpect(jsonPath("$.oneLineReviewId").value(REVIEW_ID))
                .andExpect(jsonPath("$.oneLineReview").value("양고기가 부드러워요"))
                .andExpect(jsonPath("$.topKeywords[0].code").value("TASTY"))
                .andExpect(jsonPath("$.topKeywords[0].label").value("음식이 맛있어요"))
                .andExpect(jsonPath("$.topKeywords[0].count").value(3));
    }

    private String validCreateRequest() {
        return """
                {
                  "pickId": 30,
                  "content": "양고기가 부드러워요",
                  "foodCategory": "JAPANESE",
                  "companionType": "FAMILY",
                  "visibility": "PUBLIC",
                  "imageUrls": ["https://img.pickeat.kr/reviews/1/a.jpg"],
                  "keywords": ["TASTY", "CLEAN"],
                  "spendPerPerson": "FROM_10000_TO_20000"
                }
                """;
    }

    // keywords가 null이면 필드를 아예 빼고 보낸다.
    private String createRequestWithKeywords(String keywords) {
        return """
                {
                  "pickId": 30, "content": "맛있어요", "foodCategory": "JAPANESE", "companionType": "FAMILY",
                  "visibility": "PUBLIC", "imageUrls": ["https://img.pickeat.kr/reviews/1/a.jpg"]%s
                }
                """.formatted(keywords == null ? "" : ", \"keywords\": " + keywords);
    }
}
