# 會員 Email 重設密碼功能 規格文件

---

## 0. 變更摘要（2026-12-25）

依據 PM 決策（Q-1~Q-7 與 Q-8~Q-15 的綜合決定），對初版規格作以下變更：

| 項目 | 原決策 | 新決策（本次變更） |
|------|--------|------------------|
| **資料庫** | Q-1 建議 H2 | **MySQL**，資料庫名稱固定為 `facebookpage_dev` |
| **資料庫連線** | H2 檔案模式 `./data/memberdb` | 使用環境變數 `DB_URL`、`DB_USERNAME`、`DB_PASSWORD`；設定檔**只寫佔位符**，不可寫入或印出實際密碼 |
| **Flyway migration** | H2 語法 | **MySQL 語法**（見下方「Migration SQL」） |
| **schema 變更** | 需經人工同意 | 不變；並額外規定：**啟動應用會觸發 Flyway，執行前也要先問我**；任何建表、改表、刪除都要先經我同意 |
| **單元測試** | H2 + Mockito | **移除 H2 與 `@DataJpaTest`**：單元測試僅用 Mockito 與 `@WebMvcTest`，**不可連這台 MySQL** |
| **測試會員建立** | Q-9~Q-15 尚未鎖定 | **@Profile("local") CommandLineRunner**，不存在才建立，email 從環境變數讀取；不做 dev-seed 端點，不用 `data.sql` |
| **速率限制** | Bucket4j 建議 | Bucket4j **7.6.0**，以 Maven 實際解析結果為準；單機記憶體模式 |
| **APP_FRONTEND_BASE_URL** | TBD | 本機 `http://localhost:8080/reset-password.html` |
| **寄件者 from** | TBD | 預設 `no-reply@example.com`，可用環境變數覆蓋；純文字信件 |
| **寄信時機** | afterCommit | 不變；並額外規定：**寄信改為非同步（async）**：以 `@EnableAsync` 啟用、`@Async` 方法放在**獨立的 bean**（`PasswordResetMailSender`），避免從回應時間猜出 email 是否存在 |
| **新舊密碼相同檢查** | 可選 | **不實作** |
| **全域失敗告警** | 可選 | **不實作** |
| **時間欄位型別** | TIMESTAMP | **DATETIME**（`expired_at`、`created_at`、`updated_at`），避免部分 MySQL 設定下 TIMESTAMP 欄位被自動更新；時間統一由程式以 **UTC** 處理 |

---

## 1. 功能概述與使用者故事

### 功能概述
提供會員透過註冊 Email 申請重設密碼，系統寄送含一次性連結的重設信，會員在 30 分鐘內點擊連結並設定新密碼，完成密碼重設。

### 使用者故事
- **作為** 會員  
  **我希望** 能用 Email 申請重設密碼  
  **以便** 在忘記密碼時自助恢復存取權

- **作為** 系統  
  **我需要** 確保重設連結不可猜測、一次性使用、30 分鐘過期、不洩漏帳號是否存在  
  **以防** 暴力破解、重放攻擊、使用者列舉

---

## 2. 名詞定義

| 名詞 | 定義 |
|------|------|
| **Reset Token** | 伺服器產生的高熵亂數（建議 256-bit，Base64URL 編碼），唯一對應一筆重設申請 |
| **Password Reset Request** | 會員提交 Email 申請重設的動作與記錄 |
| **Reset Link** | 含 token 的完整 URL，格式：`{FRONTEND_RESET_PAGE}?token={token}` |
| **One-time Use** | Token 使用成功即失效，不可重複使用 |
| **TTL (Time-To-Live)** | Token 有效期限：建立後 30 分鐘 |
| **Password Hash** | 使用 BCrypt（cost=12）雜湊儲存的密碼，不可逆 |
| **Rate Limit** | 同一 IP/Email 在時間窗內的請求上限，防濫用 |

---

## 3. 流程說明

### 3.1 完整流程（時序）

```mermaid
sequenceDiagram
    participant Member as 會員
    participant FE as 前端頁面
    participant API as 後端 API
    participant DB as 資料庫
    participant Mail as 信件服務

    Member->>FE: 進入「忘記密碼」頁
    FE->>API: POST /api/auth/password/reset-request {email}
    API->>DB: 查詢 email 是否存在
    alt Email 存在
        API->>DB: 建立 reset_token（hash 儲存）、expired_at=now+30min
        API->>Mail: 寄送重設信（含 reset link）
        API-->>FE: 200 OK {"message":"若帳號存在，重設信已寄出"}
    else Email 不存在
        API-->>FE: 200 OK {"message":"若帳號存在，重設信已寄出"}  // 相同回應，防列舉
    end

    Member->>Mail: 收信、點擊連結
    Member->>FE: 開啟重設密碼頁（帶 token）
    FE->>API: POST /api/auth/password/reset {token, newPassword, confirmPassword}
    API->>DB: 驗證 token 存在、未過期、未使用
    alt Token 有效
        API->>DB: 更新 password_hash、標記 token used=true
        API-->>FE: 200 OK {"message":"密碼重設成功"}
    else Token 無效/過期/已用
        API-->>FE: 400/410 錯誤
    end
```

### 3.2 關鍵時間點
| 步驟 | 時間限制 |
|------|----------|
| Token 產生 → 寄信 | 同步完成，< 2 秒 |
| Token 有效期 | **30 分鐘**（1800 秒） |
| Token 使用後 | 立即失效（DB 標記 used=true） |
| 同一 Email 重複申請 | 受速率限制（見 §5.6） |

---

## 4. API 規格

### 4.1 申請重設密碼

| 項目 | 說明 |
|------|------|
| **端點** | `POST /api/auth/password/reset-request` |
| **權限** | 公開（無需登入） |
| **請求 DTO** | `PasswordResetRequestDto` |
| **回應 DTO** | `ApiResponse<String>` |
| **HTTP 狀態碼** | 200 OK（永遠回 200，防列舉）、400 Bad Request（驗證失敗）、429 Too Many Requests（速率限制） |

#### 請求 DTO
```java
// PasswordResetRequestDto.java
public class PasswordResetRequestDto {
    @NotBlank(message = "Email 不可為空")
    @Email(message = "Email 格式錯誤")
    @Size(max = 254, message = "Email 長度不可超過 254 字元")
    private String email;
    // getter/setter
}
```

#### 回應範例
```json
// 成功（無論 email 是否存在）
{
  "success": true,
  "message": "若該 Email 已註冊，重設密碼連結已寄送至您的信箱",
  "data": null
}

// 驗證失敗
{
  "success": false,
  "message": "驗證失敗",
  "errors": {
    "email": "Email 格式錯誤"
  }
}
```

---

### 4.2 執行重設密碼（點擊連結後）

| 項目 | 說明 |
|------|------|
| **端點** | `POST /api/auth/password/reset` |
| **權限** | 公開（需攜帶有效 token） |
| **請求 DTO** | `PasswordResetConfirmDto` |
| **回應 DTO** | `ApiResponse<String>` |
| **HTTP 狀態碼** | 200 OK、400 Bad Request（驗證/密碼不符）、410 Gone（token 無效/過期/已用）、429 Too Many Requests |

#### 請求 DTO
```java
// PasswordResetConfirmDto.java
public class PasswordResetConfirmDto {
    @NotBlank(message = "Token 不可為空")
    private String token;

    @NotBlank(message = "新密碼不可為空")
    @Size(min = 8, max = 72, message = "密碼長度需 8~72 字元")
    @Pattern(
        regexp = "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[!@#$%^&*()_+\\-=\\[\\]{};':\"\\\\|,.<>/?]).+$",
        message = "密碼需包含大小寫字母、數字、特殊符號各至少一個"
    )
    private String newPassword;

    @NotBlank(message = "確認密碼不可為空")
    private String confirmPassword;
    // getter/setter
}
```

#### 回應範例
```json
// 成功
{
  "success": true,
  "message": "密碼重設成功，請使用新密碼登入",
  "data": null
}

// Token 無效/過期/已用
{
  "success": false,
  "message": "重設連結無效或已過期，請重新申請",
  "data": null
}

// 密碼不符
{
  "success": false,
  "message": "驗證失敗",
  "errors": {
    "confirmPassword": "兩次輸入的密碼不一致"
  }
}
```

---

### 4.3 驗證規則總表

| 欄位 | 規則 |
|------|------|
| email | 必填、Email 格式、≤254 字元 |
| token | 必填、Base64URL 格式（43 字元，對應 256-bit） |
| newPassword | 必填、8~72 字元、至少 1 大寫、1 小寫、1 數字、1 特殊符號 |
| confirmPassword | 必填、需與 newPassword 相同 |

> 密碼最大 72 字元：BCrypt 截斷限制

---

## 5. 安全性需求

### 5.1 Token 不可猜測
- 使用 `SecureRandom` 產生 256-bit (32 bytes) 亂數
- Base64URL 編碼（無 padding），長度 43 字元
- **資料庫僅儲存 SHA-256(token)** 或 BCrypt(token)，不存明文

### 5.2 一次性使用
- DB 欄位 `used BOOLEAN DEFAULT FALSE`
- 驗證成功時 `UPDATE ... SET used=TRUE WHERE token_hash=? AND used=FALSE`
- 受影響行數 = 0 視為已用/無效

### 5.3 30 分鐘過期
- DB 欄位 `expired_at DATETIME NOT NULL`
- 過期判斷由程式以 **UTC** 時間比對（`expired_at` > 現在 UTC 時間 且 `used = FALSE`），不依賴 DB 時區函式
- 過期記錄由排程/手動清理（建議保留 7 天供稽核）

### 5.4 不洩漏「Email 是否存在」
- 申請端點**永遠回 200 OK**，訊息統一為「若該 Email 已註冊，重設連結已寄送」
- 不回傳「Email 不存在」或「已寄送」之差異

### 5.5 密碼強度與雜湊儲存
- 密碼規則：§4.3 規則
- 雜湊：**BCrypt cost=12**（Spring Security `BCryptPasswordEncoder(12)`）
- 不可使用 MD5、SHA-1、SHA-256 等快速雜湊

### 5.6 速率限制
| 維度 | 限制 | 說明 |
|------|------|------|
| 同一 IP 申請 | 5 次 / 15 分鐘 | 防濫發信件 |
| 同一 Email 申請 | 3 次 / 小時 | 防針對性騷擾 |
| 同一 IP 驗證 Token | 20 次 / 15 分鐘 | 防暴力猜測 token |
| 全域 Token 驗證失敗 | 100 次 / 分鐘 | 觸發告警/封鎖 |

> **本次決策：** 僅實作 IP / Email 級速率限制（Bucket4j 7.x，單機記憶體）；「全域 Token 驗證失敗 100 次/分鐘告警」不實作。

### 5.7 其他安全考量
- 重設信件內容**不包含**密碼、不記載 token 明文（僅連結）；純文字信件
- 連結使用 HTTPS、SameSite=Lax Cookie（若前端同域）
- Token 連結點擊後，前端應清除 URL 參數（`history.replaceState`）
- **寄信為非同步（async）**：以 `@EnableAsync` 啟用、`@Async` 寄信方法放在**獨立的 bean**（`PasswordResetMailSender`），於交易提交後觸發，避免從回應時間猜出 email 是否存在；寄信失敗只記錯誤日誌，仍回 200
- 日誌**不記錄 token 與密碼**，email 遮罩；僅記事件與計數

---

## 6. 資料模型（建議）

> **注意**：DB schema 變更需經人工同意（CLAUDE.md 規範）；**任何建表、改表、刪除都要先經我同意**。資料庫名稱固定為 `facebookpage_dev`。時間欄位一律採 **`DATETIME`**（非 `TIMESTAMP`），避免部分 MySQL 設定下 TIMESTAMP 欄位被自動更新；時間值統一由**程式以 UTC** 寫入與比對。

### 6.1 會員表 `member`（若不存在需新增）

```sql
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
```

> `updated_at` 由 Entity `@PreUpdate` 維護，不依賴資料庫 `ON UPDATE CURRENT_TIMESTAMP`；時間值由程式以 **UTC** 寫入（`LocalDateTime.now(ZoneOffset.UTC)`）。

### 6.2 重設 Token 表 `password_reset_token`

```sql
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
```

---

## 6.3 Migration SQL（Flyway）

檔案：`src/main/resources/db/migration/V1__init_member_and_reset_token.sql`

```sql
-- V1__init_member_and_reset_token.sql
-- ⚠️ DB schema 變更需經人工同意（CLAUDE.md）
-- 資料庫名稱：facebookpage_dev；任何建表/改表/刪除均需先同意
-- 建立前，請先確認已同意以下 SQL，再執行 Flyway
-- 時間欄位採 DATETIME（非 TIMESTAMP），時間值由程式以 UTC 寫入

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
```

---

## 7. 邊界與例外情境

| 情境 | 處理方式 | HTTP 狀態碼 |
|------|----------|-------------|
| Email 格式錯誤 | 回傳驗證錯誤訊息 | 400 |
| Email 未註冊 | **同成功訊息**，不洩漏 | 200 |
| Email 已被鎖定/刪除 | **同成功訊息**，不寄信（內部略過） | 200 |
| Token 不存在 | 統一「連結無效或已過期」 | 410 |
| Token 已過期 | 統一「連結無效或已過期」 | 410 |
| Token 已使用 | 統一「連結無效或已過期」 | 410 |
| 新密碼與確認不符 | 回傳欄位錯誤 | 400 |
| 新密碼不符合強度 | 回傳欄位錯誤 | 400 |
| 新密碼與舊密碼相同 | **不實作**（本次決策） | — |
| 速率限制觸發 | 回傳 `Retry-After` 標頭 | 429 |
| 信件寄送失敗（SMTP 錯誤） | 記錄錯誤日誌，**仍回 200**（不洩漏） | 200 |
| 系統異常（DB/信件服務掛掉） | 統一例外處理器回 500，記錄完整堆疊 | 500 |

---

## 8. 驗收條件（Acceptance Criteria）

| 編號 | Given | When | Then |
|------|-------|------|------|
| **AC-1** | 會員輸入已註冊 Email | 呼叫 `/reset-request` | 回 200、寄出重設信、DB 建立 token_hash、expired_at=now+30min、used=false |
| **AC-2** | 會員輸入未註冊 Email | 呼叫 `/reset-request` | 回 200、訊息同 AC-1、**不寄信、不建 token** |
| **AC-3** | 同一 IP 15 分鐘內呼叫第 6 次 `/reset-request` | 呼叫端點 | 回 429、含 `Retry-After` |
| **AC-4** | 同一 Email 1 小時內呼叫第 4 次 `/reset-request` | 呼叫端點 | 回 429 |
| **AC-5** | 會員點擊信中連結（token 有效、未過期、未用） | 呼叫 `/reset` 帶正確 token、符合強度密碼 | 回 200、密碼更新為 BCrypt hash、token 標記 used=true |
| **AC-6** | 會員用已用過的 token 重設 | 呼叫 `/reset` | 回 410、「連結無效或已過期」 |
| **AC-7** | 會員用過期 token（>30 分鐘）重設 | 呼叫 `/reset` | 回 410、「連結無效或已過期」 |
| **AC-8** | 會員用不存在的 token 重設 | 呼叫 `/reset` | 回 410、「連結無效或已過期」 |
| **AC-9** | 會員提交 newPassword ≠ confirmPassword | 呼叫 `/reset` | 回 400、欄位錯誤 `confirmPassword` |
| **AC-10** | 會員提交弱密碼（純數字、<8 字元、缺大寫等） | 呼叫 `/reset` | 回 400、欄位錯誤 `newPassword` |
| **AC-11** | 重設成功後，會員用舊密碼登入（若有登入 API） | 登入 | 失敗（舊密碼已失效） |
| **AC-12** | 重設成功後，會員用新密碼登入 | 登入 | 成功 |
| **AC-13** | 信件寄送失敗（SMTP 例外） | 呼叫 `/reset-request`（有效 Email） | 回 200、記錄錯誤日誌、不拋出給前端 |
| **AC-14** | Token 驗證時 DB 查無資料 | 呼叫 `/reset` | 回 410、不洩漏 token 細節 |
| **AC-15** | 並發：同一 token 同時被兩個請求使用 | 並發呼叫 `/reset` | 僅一個成功（DB 行級鎖/樂觀鎖），另一個 410 |

---

## 9. 待 PM 確認問題清單（已決）

| 編號 | 問題 | 已決定方案 | 影響 |
|------|------|-----------|------|
| **Q-1** | **會員資料存哪？** 目前專案無 DB、無 JPA、無 User/Member entity | **MySQL（資料庫名稱固定為 `facebookpage_dev`）**，連線使用環境變數 `DB_URL`、`DB_USERNAME`、`DB_PASSWORD`；設定檔只寫佔位符，**不可寫入或印出實際密碼**；啟動應用會觸發 Flyway，**執行前也要先問我**；**單元測試不可連這台 MySQL** | 資料庫相依套件（mysql-connector-j + flyway-mysql）、Entity 設計、Migration 腳本（MySQL 語法）、測試策略 |
| **Q-2** | **是否已有既有會員表/資料來源？** | **A. 無，全新建立** | 全新 `member` 與 `password_reset_token` 表 |
| **Q-3** | **寄信 SMTP/供應商？憑證誰提供？** | **自訂**：本機用 Mailpit 測試寄信（SMTP localhost:1025）；正式環境走 `SPRING_MAIL_*` 環境變數；**不可動正式環境密鑰** | 需 PM/運維提供正式環境測試帳號或沙箱 |
| **Q-4** | **重設連結導向哪個前端頁面？** | **B. 簡易靜態 HTML 頁面**；token 以 `?token=` 傳遞；本機 APP_FRONTEND_BASE_URL = `http://localhost:8080/reset-password.html` | 決定前端基底 URL、token 傳遞方式（query param） |
| **Q-5** | **密碼雜湊方案** | **A. BCrypt cost=12** | `PasswordEncoder` Bean 選擇 |
| **Q-6** | **是否要速率限制/驗證碼？** | **A. 僅 IP / Email 級速率限制**（Bucket4j 7.x，單機記憶體） | 需配置 rate-limit 參數 |
| **Q-7** | **需不需要既有登入功能？** | **A. 無登入系統，僅做密碼重設 API** | 不引入 `spring-boot-starter-security`；僅用 `spring-security-crypto` |
| **Q-8** | Token 儲存方式？ | **A. DB 存 SHA-256(token)+過期時間+是否已使用**，明文不入庫 | `password_reset_token` 表設計 |
| **Q-9** | 重設信件內容與頻率？ | **C 偏向**：信中僅含連結；允許重新申請，舊 token 立即失效 | 重複申請時 `invalidateAllByMemberId` |
| **Q-10** | 速率限制實作方式？ | **C. Bucket4j**（單機記憶體模式） | 版本 7.6.0，以 Maven 解析為準 |
| **Q-11** | 重設成功後 Session/Token 狀態？ | **A. 無登入功能，不影響** | 不適用 |
| **Q-12** | DB Schema 變更授權流程？ | **A. 人工同意後 Flyway Migration**；執行前必須先問我 | Flyway 執行時機需人工確認 |
| **Q-13** | 測試環境？ | **純單元測試**：Service 層 Mockito、Controller 層 `@WebMvcTest`；**不使用 H2、不使用 `@DataJpaTest`**，**不連這台 MySQL** | 無資料庫相依即可執行測試 |
| **Q-14** | 前端跳轉方式？ | **自訂**：本次無登入頁，在重設頁直接顯示成功或失敗訊息 | 靜態頁以 fetch 顯示訊息，不跳轉 |
| **Q-15** | 監控與稽核需求？ | **A. 僅基本計數與日誌**，**日誌不可記錄 token 與密碼** | 日誌遮罩 |

---

## 10. 實作待辦（不含程式碼，供開發參考）

1. **依賴新增**（pom.xml）：
   - `spring-boot-starter-data-jpa`
   - `spring-boot-starter-mail`（本機測試 Mailpit；正式走 `SPRING_MAIL_*` 環境變數）
   - `spring-security-crypto`（**不**引入 `spring-boot-starter-security`，避免自動啟用登入/CSRF）
   - `mysql-connector-j`（runtime，資料庫 `facebookpage_dev`）
   - `org.flywaydb:flyway-core` 與 `org.flywaydb:flyway-mysql`（MySQL 語法 migration）
   - `com.github.vladimir-bukhtoyarov:bucket4j-core:7.6.0`（以 Maven 實際解析結果為準；Java 8 相容）
   - **不引入 `com.h2database:h2`**（本次決策：不使用 H2、不使用 `@DataJpaTest`）

2. **設定檔**（application.properties，**只寫佔位符，不可寫入或印出實際密碼**）：
   - `spring.datasource.url=${DB_URL}`
   - `spring.datasource.username=${DB_USERNAME}`
   - `spring.datasource.password=${DB_PASSWORD}`
   - `spring.jpa.hibernate.ddl-auto=validate`
   - `spring.jpa.properties.hibernate.jdbc.time_zone=UTC`（時間統一以 UTC 處理）
   - `spring.flyway.enabled=true`，migration 執行前需經人工同意
   - `spring.mail.*`（本機 Mailpit；正式以 `SPRING_MAIL_*` 覆寫）
   - `app.password-reset.token-ttl-minutes=30`
   - `app.password-reset.frontend-base-url=http://localhost:8080/reset-password.html`
   - `app.password-reset.mail-from=${APP_MAIL_FROM:no-reply@example.com}`（純文字信件）
   - rate-limit 參數（Bucket4j 7.x，單機記憶體）

3. **Entity / Repository / Service / Controller** 依 CLAUDE.md 分層建立

4. **Flyway Migration**：`db/migration/V1__init_member_and_reset_token.sql`（MySQL 語法，見 §6.3）

5. **測試會員建立**：`@Profile("local")` 的 `CommandLineRunner`（不存在才建立），email 從環境變數讀取；不做 dev-seed 端點，不用 `data.sql`

6. **非同步寄信組態**：組態類別加上 **`@EnableAsync`**；`@Async` 寄信方法放在**獨立的 bean**（`PasswordResetMailSender`），於交易提交後（afterCommit）呼叫

7. **單元測試**：Service 層 Mockito（mock Repository）、Controller 層 `@WebMvcTest`；**不使用 H2、不使用 `@DataJpaTest`**，**不連這台 MySQL**

8. **整合測試**：本次不實作；若日後需連 `facebookpage_dev` 驗證，須先取得同意才可連線、執行 migration

---

## 11. 版本記錄

| 版本 | 日期 | 作者 | 變更摘要 |
|------|------|------|----------|
| 1.0 | 2025-XX-XX | Analyst | 初版規格 |
| 1.1 | 2026-12-25 | Analyst / PM | 資料庫由 H2 改為 MySQL（`facebookpage_dev`，環境變數連線、Flyway MySQL 語法、執行前人工同意）；測試會員用 `@Profile("local")` CommandLineRunner；Bucket4j 7.6.0；寄信非同步；純文字信件；不實作新舊密碼檢查與全域失敗告警；列出 Migration SQL |
| 1.2 | 2026-12-25 | PM / Analyst | 時間欄位 TIMESTAMP → **DATETIME**（時間統一由程式以 UTC 處理）；**移除 H2 與 `@DataJpaTest`**（單元測試僅 Mockito + `@WebMvcTest`）；註明 **`@EnableAsync`** 且 `@Async` 寄信方法放在獨立 bean |
