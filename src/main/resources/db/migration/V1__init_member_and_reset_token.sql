-- V1__init_member_and_reset_token.sql
-- ⚠️ DB schema 變更需經人工同意（CLAUDE.md）
-- 資料庫名稱：facebookpage_dev；任何建表/改表/刪除均需先同意
-- 建立前，請先確認已同意以下 SQL，再執行 Flyway
-- 時間欄位採 DATETIME（非 TIMESTAMP），避免部分 MySQL 設定下 TIMESTAMP 欄位被自動更新；
-- 時間值由程式以 UTC 寫入。

CREATE TABLE member (
    id              BIGINT NOT NULL AUTO_INCREMENT,
    email           VARCHAR(254) NOT NULL,
    password_hash   VARCHAR(100) NOT NULL,
    nickname        VARCHAR(50),
    status          VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    created_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_member_email (email)
);

CREATE TABLE password_reset_token (
    id         BIGINT NOT NULL AUTO_INCREMENT,
    member_id  BIGINT NOT NULL,
    token_hash VARCHAR(64) NOT NULL,
    expired_at DATETIME NOT NULL,
    used       BOOLEAN NOT NULL DEFAULT FALSE,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_prt_token_hash (token_hash),
    CONSTRAINT fk_prt_member FOREIGN KEY (member_id) REFERENCES member (id)
);

CREATE INDEX ix_prt_member_used ON password_reset_token (member_id, used);
CREATE INDEX ix_prt_expired_at ON password_reset_token (expired_at);
