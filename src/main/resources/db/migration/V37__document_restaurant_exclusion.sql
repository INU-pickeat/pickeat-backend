COMMENT ON COLUMN restaurants.excluded_at IS '운영자 검토 또는 Google 자동 판정으로 추천 후보에서 제외된 시각';
COMMENT ON COLUMN restaurants.excluded_reason IS '운영자 검토 메모 또는 Google 자동 판정 사유(GOOGLE_CLOSED_PERMANENTLY, GOOGLE_NOT_FOUND)';
COMMENT ON COLUMN restaurants.external_data_refreshed_at IS '외부 장소 정보를 갱신하거나 Google 영업 상태를 확인한 시각';
