ALTER TABLE reviews ADD COLUMN thumbnail_url VARCHAR(500);
COMMENT ON COLUMN reviews.thumbnail_url IS '기존 후기의 첫 사진을 축소한 공개 피드용 썸네일 URL';

-- 썸네일 파일을 올린 시점의 후기만 대상으로 삼기 위해 ID 상한을 32로 고정한다.
UPDATE reviews AS review
SET thumbnail_url = regexp_replace(first_image.image_url, '/([^/]+)$', E'/thumbnails/\\1')
FROM (
    SELECT DISTINCT ON (review_id) review_id, image_url
    FROM review_images
    WHERE review_id <= 32
    ORDER BY review_id, display_order, id
) AS first_image
WHERE review.id = first_image.review_id;
