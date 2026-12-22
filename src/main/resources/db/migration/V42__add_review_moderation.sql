-- 후기 신고, 작성자 차단, 관리자 숨김. 숨김은 작성자가 고르는 공개 범위(visibility)와 따로 둔다.
ALTER TABLE reviews ADD COLUMN hidden_at TIMESTAMPTZ;

CREATE TABLE review_reports (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    review_id   BIGINT NOT NULL REFERENCES reviews (id) ON DELETE CASCADE,
    member_id   BIGINT NOT NULL REFERENCES members (id) ON DELETE CASCADE,
    reason      VARCHAR(30) NOT NULL,
    detail      VARCHAR(300),
    status      VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    created_at  TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    reviewed_at TIMESTAMPTZ,

    CONSTRAINT review_reports_review_member_unique UNIQUE (review_id, member_id),
    CONSTRAINT review_reports_reason_check
        CHECK (reason IN ('ABUSE', 'SEXUAL', 'SPAM', 'FALSE_INFO', 'PRIVACY', 'PROFILE', 'OTHER')),
    CONSTRAINT review_reports_status_check CHECK (status IN ('PENDING', 'ACCEPTED', 'REJECTED'))
);

CREATE INDEX review_reports_member_id_idx ON review_reports (member_id);

CREATE TABLE member_blocks (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    member_id         BIGINT NOT NULL REFERENCES members (id) ON DELETE CASCADE,
    blocked_member_id BIGINT NOT NULL REFERENCES members (id) ON DELETE CASCADE,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT member_blocks_unique UNIQUE (member_id, blocked_member_id),
    CONSTRAINT member_blocks_not_self CHECK (member_id <> blocked_member_id)
);

CREATE INDEX member_blocks_blocked_member_id_idx ON member_blocks (blocked_member_id);

COMMENT ON COLUMN reviews.hidden_at IS '관리자가 숨긴 시각. NULL이 아니면 작성자 본인에게만 보인다';
COMMENT ON TABLE review_reports IS '후기 신고. 운영자가 관리자 화면에서 숨김(ACCEPTED) 또는 문제 없음(REJECTED)으로 처리한다';
COMMENT ON TABLE member_blocks IS '작성자 차단. 차단한 회원(member_id)에게만 상대의 후기와 좋아요 알림이 보이지 않는다';
