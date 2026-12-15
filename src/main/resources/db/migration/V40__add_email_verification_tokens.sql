-- 기존 행에는 용도와 토큰 해시가 없다. 진행 중이던 인증은 인증번호를 새로 받아야 한다.
ALTER TABLE email_verifications
    ADD COLUMN purpose VARCHAR(20),
    ADD COLUMN token_hash VARCHAR(64),
    ADD CONSTRAINT email_verifications_purpose CHECK (purpose IN ('SIGNUP', 'PASSWORD_RESET'));

COMMENT ON COLUMN email_verifications.purpose IS '인증번호 발송 용도. 이전 인증 행은 NULL';
COMMENT ON COLUMN email_verifications.token_hash IS '확인 시 발급한 일회용 토큰의 SHA-256 해시';
