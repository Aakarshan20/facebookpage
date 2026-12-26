# 會員密碼重設功能 設計文件 (Design)

> 依據：`docs/specs/password-reset.md`（analyst 規格）+ PM 決策 Q-1~Q-15。
> 本文件只提供「骨架 / 介面簽名 / SQL / 流程圖 / 設定」，**不含完整實作**；developer 依此實作不需再做架構決策。
> ⚠️ DB schema 變更需人工同意後才可執行（CLAUDE.md）。本文件的 `V1__` migration 屬「待核准」項目。

---

## 0. 決策鎖定（本設計已依 PM 決策定案）

| 決策 | 內容 | 設計落點 |
|------|------|----------|
| Q-1 | **MySQL**，資料庫固定 `facebookpage_dev`；連線走環境變數 `DB_URL`、`DB_USERNAME`、`DB_PASSWORD`（設定檔只寫佔位符，**不可寫入或印出實際密碼**） | `spring.datasource.url=${DB_URL}` 等佔位符；任何建表/改表/刪除與 Flyway 執行前均需人工同意 |
| Q-2 | 全新建立會員表 | `V1__init_member_and_reset_token.sql` 建 `member` |
| Q-3 | 本機 Mailpit（localhost:1025 / UI:8025）；正式走環境變數 | `spring.mail.*` 以 `${SPRING_MAIL_*}` 佔位 |
| Q-4 | 靜態頁 `/reset-password.html`，token 走 `?token=` | `src/main/resources/static/reset-password.html` |
| Q-5 | BCrypt cost=12 | `PasswordEncoderConfig` 建 `BCryptPasswordEncoder(12)` |
| Q-6 | 僅 IP / Email 速率限制 | `RateLimiterService`（Bucket4j） |
| Q-7 | 無登入系統 | **不引入 `spring-boot-starter-security`**，僅引入 `spring-security-crypto` |
| Q-8 | DB 存 `token_hash(SHA-256)`、`expired_at`、`used`；明文不入庫 | `password_reset_token` 表 + `TokenGenerator` |
| Q-9 | 允許重複申請，舊 token 立即失效 | 建立新 token 前 `invalidateAllByMemberId` |
| Q-10 | Bucket4j 單機記憶體模式（無 Redis） | `bucket4j-core`，`ConcurrentHashMap<String,Bucket>` |
| Q-11 | 無登入，不影響 | 無 Session / Refresh Token 需撤銷 |
| Q-12 | Flyway migration；任何建表/改表/刪除都要先經同意，**啟動應用觸發 Flyway 前也要先問** | `src/main/resources/db/migration/V1__...sql`（MySQL 語法） |
| Q-13 | 僅 Mockito + `@WebMvcTest`；**不使用 H2、不使用 `@DataJpaTest`**；**單元測試不可連這台 MySQL** | 見 §11 |
| Q-14 | 重設頁直接顯示成功/失敗，無登入頁跳轉 | 前端頁以 fetch 顯示訊息 |
| Q-15 | 僅基本計數與日誌，**日誌不可記錄 token 與密碼** | 日誌遮罩，見 §12 |

---

## 1. 依賴新增（pom.xml 完整片段）

新增於 `<dependencies>` 內（既有 `spring-boot-starter-web` 與 `spring-boot-starter-test` 保留不動）：

```xml
<dependencies>
    <!-- 既有 -->
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-web</artifactId>
    </dependency>

    <!-- 新增：Bean Validation（Boot 2.3+ 起 web starter 不再內含，缺此 @Valid/@NotBlank/@Email 不生效） -->
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-validation</artifactId>
    </dependency>

    <!-- 新增：JPA / Hibernate -->
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-data-jpa</artifactId>
    </dependency>

    <!-- 新增：JavaMail（JavaMailSender） -->
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-mail</artifactId>
    </dependency>

    <!-- 新增：僅取 BCryptPasswordEncoder；不引入 starter-security 以免自動啟用登入/CSRF 過濾鏈 -->
    <dependency>
        <groupId>org.springframework.security</groupId>
        <artifactId>spring-security-crypto</artifactId>
    </dependency>

    <!-- 新增：Flyway（版本交由 parent 管理；Boot 2.7.0 ≈ Flyway 8.5.x） -->
    <dependency>
        <groupId>org.flywaydb</groupId>
        <artifactId>flyway-core</artifactId>
    </dependency>

    <!-- 新增：Flyway MySQL 支援（Flyway 8.2+ 拆分為獨立模組，MySQL migration 必需） -->
    <dependency>
        <groupId>org.flywaydb</groupId>
        <artifactId>flyway-mysql</artifactId>
    </dependency>

    <!-- 新增：MySQL driver（Boot 2.7 BOM 管理 mysql:mysql-connector-java 8.0.x，相容 MySQL 5.7/8.0；
         正式 DB：facebookpage_dev，連線資訊由環境變數提供，不寫入設定檔） -->
    <dependency>
        <groupId>mysql</groupId>
        <artifactId>mysql-connector-java</artifactId>
        <scope>runtime</scope>
    </dependency>

    <!-- 新增：Bucket4j 單機記憶體限流。7.x 為最後支援 Java 8 的主線；8.x 需 Java 17，勿用 -->
    <dependency>
        <groupId>com.github.vladimir-bukhtoyarov</groupId>
        <artifactId>bucket4j-core</artifactId>
        <version>7.6.0</version>
    </dependency>

    <!-- 既有：測試 -->
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-test</artifactId>
        <scope>test</scope>
    </dependency>
</dependencies>
```

> 版本說明：`spring-boot-starter-*`、`spring-security-crypto`、`flyway-core`、`flyway-mysql`、`mysql-connector-java` 皆由 `spring-boot-starter-parent:2.7.0` 的 BOM 管理，**勿自行指定版本**，避免與 Boot 2.7 不相容。`bucket4j-core` 不受 Boot 管理，需明確指定（7.6.0，Java 8 相容；以 Maven 實際解析結果為準）。H2 **不引入**。

---

## 2. 設定檔（application.properties 新增段落）

專案現用 `application.properties`，沿用之（若日後改 `.yml`，語意等價）。新增段落如下：

```properties
# ===== MySQL 資料庫（只使用 facebookpage_dev；連線資訊一律由環境變數提供）=====
# DB_URL 必須指向 facebookpage_dev，例如：
#   jdbc:mysql://<host>:3306/facebookpage_dev?useSSL=false&serverTimezone=Asia/Taipei
spring.datasource.url=${DB_URL}
spring.datasource.username=${DB_USERNAME}
spring.datasource.password=${DB_PASSWORD}
# ⚠️ 設定檔只寫佔位符；不可寫入或印出實際密碼

# ===== JPA（schema 由 Flyway 管理，validate 檢查 Entity 與表一致）=====
spring.jpa.hibernate.ddl-auto=validate
spring.jpa.open-in-view=false
spring.jpa.show-sql=false
spring.jpa.properties.hibernate.jdbc.time_zone=UTC

# ===== Flyway（⚠️ 啟動應用會觸發 Flyway；執行前必須先取得人工同意）=====
spring.flyway.enabled=true
spring.flyway.locations=classpath:db/migration
spring.flyway.baseline-on-migrate=false

# ===== Mail（本機 Mailpit；正式以環境變數覆寫）=====
spring.mail.host=${SPRING_MAIL_HOST:localhost}
spring.mail.port=${SPRING_MAIL_PORT:1025}
spring.mail.username=${SPRING_MAIL_USERNAME:}
spring.mail.password=${SPRING_MAIL_PASSWORD:}
spring.mail.properties.mail.smtp.auth=${SPRING_MAIL_SMTP_AUTH:false}
spring.mail.properties.mail.smtp.starttls.enable=${SPRING_MAIL_STARTTLS:false}

# ===== 自訂參數：密碼重設 =====
app.password-reset.token-ttl-minutes=30
app.password-reset.frontend-base-url=${APP_FRONTEND_BASE_URL:http://localhost:8080/reset-password.html}
app.password-reset.mail-from=${APP_MAIL_FROM:no-reply@example.com}
app.password-reset.mail-subject=重設密碼通知

# ===== 速率限制（Bucket4j 記憶體模式）=====
app.rate-limit.reset-request.ip.capacity=5
app.rate-limit.reset-request.ip.period-minutes=15
app.rate-limit.reset-request.email.capacity=3
app.rate-limit.reset-request.email.period-minutes=60
app.rate-limit.reset.ip.capacity=20
app.rate-limit.reset.ip.period-minutes=15
```

> 連線與啟動：`DB_URL`、`DB_USERNAME`、`DB_PASSWORD` 由環境變數提供（設定檔只寫佔位符，不寫入或印出實際密碼）；**啟動應用會觸發 Flyway，執行前必須先取得人工同意**（任何建表、改表、刪除都要先同意）。

---

## 3. 分層類別圖

新增程式皆置於子套件 `com.iiooiio.facebookapi.passwordreset`，沿用既有 `controller → service → repository` 慣例。

```mermaid
classDiagram
    direction LR
    class PasswordResetController {
        -PasswordResetService service
        -ClientIpResolver ipResolver
        +requestReset(dto, request) ResponseEntity
        +confirmReset(dto, request) ResponseEntity
    }
    class PasswordResetService {
        <<interface>>
        +requestReset(email, clientIp) void
        +confirmReset(token, newPassword, confirmPassword, clientIp) void
    }
    class PasswordResetServiceImpl {
        -MemberRepository memberRepo
        -PasswordResetTokenRepository tokenRepo
        -RateLimiterService rateLimiter
        -PasswordResetMailSender mailSender
        -TokenGenerator tokenGenerator
        -PasswordEncoder passwordEncoder
        -AppProperties props
    }
    class MemberRepository {
        <<interface>>
        +findByEmail(email) Optional~Member~
    }
    class PasswordResetTokenRepository {
        <<interface>>
        +findByTokenHash(hash) Optional
        +invalidateAllByMemberId(memberId) int
        +markUsed(id) int
    }
    class RateLimiterService {
        +checkResetRequest(ip, email) void
        +checkResetConfirm(ip) void
    }
    class PasswordResetMailSender {
        +sendResetLink(to, link) void
    }
    class TokenGenerator {
        +generateRawToken() String
        +sha256Hex(raw) String
    }
    class ClientIpResolver {
        +resolve(request) String
    }
    class Member {
        Long id
        String email
        String passwordHash
        MemberStatus status
    }
    class PasswordResetToken {
        Long id
        Member member
        String tokenHash
        LocalDateTime expiredAt
        boolean used
    }
    class PasswordResetRequestDto {
        String email
    }
    class PasswordResetConfirmDto {
        String token
        String newPassword
        String confirmPassword
    }
    class ApiResponse~T~
    class GlobalExceptionHandler

    PasswordResetController --> PasswordResetService
    PasswordResetController --> ClientIpResolver
    PasswordResetServiceImpl ..|> PasswordResetService
    PasswordResetServiceImpl --> MemberRepository
    PasswordResetServiceImpl --> PasswordResetTokenRepository
    PasswordResetServiceImpl --> RateLimiterService
    PasswordResetServiceImpl --> PasswordResetMailSender
    PasswordResetServiceImpl --> TokenGenerator
    PasswordResetServiceImpl --> ApiResponse : 由 controller 包裝
    MemberRepository --> Member
    PasswordResetTokenRepository --> PasswordResetToken
    PasswordResetToken --> Member
```

套件配置：
- `passwordreset.controller`：`PasswordResetController`
- `passwordreset.service`：`PasswordResetService`、`PasswordResetServiceImpl`、`RateLimiterService`、`PasswordResetMailSender`、`TokenGenerator`、`ClientIpResolver`
- `passwordreset.repository`：`MemberRepository`、`PasswordResetTokenRepository`
- `passwordreset.domain`：`Member`、`MemberStatus`、`PasswordResetToken`
- `passwordreset.dto`：`PasswordResetRequestDto`、`PasswordResetConfirmDto`、`ApiResponse`
- `passwordreset.config`：`AppProperties`（`@ConfigurationProperties`）、`PasswordEncoderConfig`、`Bucket4jProperties`、`LocalMemberSeeder`（`@Profile("local")` 的 `CommandLineRunner`，測試會員不存在才建立，email 由環境變數讀取）
- `passwordreset.exception`：`GlobalExceptionHandler`、`InvalidTokenException`、`RateLimitExceededException`、`PasswordMismatchException`、`BusinessException`

---

## 4. 資料庫設計

### 4.1 Flyway migration `src/main/resources/db/migration/V1__init_member_and_reset_token.sql`

```sql
-- V1__init_member_and_reset_token.sql
-- ⚠️ DB schema 變更需經人工同意（CLAUDE.md）
-- 資料庫名稱：facebookpage_dev；任何建表、改表、刪除均需先同意
-- 建立前，請先確認已同意以下 SQL，再執行 Flyway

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

> 說明：
> - **MySQL 語法**；建議 `facebookpage_dev` 建立時採用 `utf8mb4` 字元集與 InnoDB（MySQL 5.7+ 預設引擎）。
> - 時間欄位一律用 **`DATETIME`**（非 `TIMESTAMP`）：`TIMESTAMP` 在部分 MySQL 設定（`explicit_defaults_for_timestamp=OFF`）下會被自動更新，且受時區轉換影響；`DATETIME` 無此行為。時間值統一由**程式以 UTC** 寫入與比對。
> - `updated_at` 由 Entity `@PreUpdate` 維護，不依賴 `ON UPDATE CURRENT_TIMESTAMP`。
> - `token_hash` 用 `VARCHAR(64)`（不用 `CHAR`），避免 Hibernate `ddl-auto=validate` 對 CHAR/VARCHAR 型別判定不一致。
> - `uk_prt_token_hash` 唯一索引同時作為 token 查詢索引（指數前綴不需另建）。
> - 過期記錄清理（保留 7 天供稽核）為選配，非本次必要。
> - ⚠️ 此 migration 屬「待人工同意」項目；**啟動應用會觸發 Flyway，執行前必須先取得同意**。

### 4.2 Entity 對應

`Member`（`passwordreset.domain.Member`）：

```java
@Entity
@Table(name = "member")
public class Member {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 254, unique = true)
    private String email;

    @Column(name = "password_hash", nullable = false, length = 100)
    private String passwordHash;

    @Column(length = 50)
    private String nickname;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private MemberStatus status = MemberStatus.ACTIVE;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    protected Member() { }            // JPA 需要 no-arg

    public Member(String email, String passwordHash, String nickname) { /* ... */ }

    @PrePersist
    void onCreate() { this.createdAt = this.updatedAt = LocalDateTime.now(ZoneOffset.UTC); }

    @PreUpdate
    void onUpdate() { this.updatedAt = LocalDateTime.now(ZoneOffset.UTC); }

    // getters/setters ...
    // equals/hashCode：以 id 為準；id 為 null（尚未持久化）時視為不同物件
    @Override public boolean equals(Object o) { /* id != null && id.equals(((Member)o).id) */ }
    @Override public int hashCode() { /* Objects.hash(id) */ }
}
```

`MemberStatus` 列舉：`ACTIVE, LOCKED, DELETED`。

`PasswordResetToken`（`passwordreset.domain.PasswordResetToken`）：

```java
@Entity
@Table(name = "password_reset_token")
public class PasswordResetToken {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "member_id", nullable = false)
    private Member member;

    @Column(name = "token_hash", nullable = false, length = 64, unique = true)
    private String tokenHash;

    @Column(name = "expired_at", nullable = false)
    private LocalDateTime expiredAt;

    @Column(nullable = false)
    private boolean used = false;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    protected PasswordResetToken() { }

    public PasswordResetToken(Member member, String tokenHash, LocalDateTime expiredAt) { /* ... */ }

    @PrePersist
    void onCreate() { this.createdAt = LocalDateTime.now(ZoneOffset.UTC); }

    // getters/setters、equals/hashCode 同 Member（以 id 為準）
}
```

> 時間型別統一用 `LocalDateTime`（對應 MySQL **`DATETIME`**，欄位本身不帶時區）；**程式一律以 UTC** 產生與比對時間（`LocalDateTime.now(ZoneOffset.UTC)`），並設定 `spring.jpa.properties.hibernate.jdbc.time_zone=UTC`、`DB_URL` 帶 `serverTimezone=UTC`，避免時區歧異。

### 4.3 Repository 介面

`MemberRepository`：

```java
public interface MemberRepository extends JpaRepository<Member, Long> {
    Optional<Member> findByEmail(String email);
}
```

`PasswordResetTokenRepository`：

```java
public interface PasswordResetTokenRepository extends JpaRepository<PasswordResetToken, Long> {

    Optional<PasswordResetToken> findByTokenHash(String tokenHash);

    // 申請新 token 時，讓該會員所有未用 token 立即失效（Q-9）
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update PasswordResetToken t set t.used = true " +
           "where t.member.id = :memberId and t.used = false")
    int invalidateAllByMemberId(@Param("memberId") Long memberId);

    // 一次性使用 + 併發保護：受影響行數 0 代表已被他人使用（AC-15）
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update PasswordResetToken t set t.used = true " +
           "where t.id = :id and t.used = false")
    int markUsed(@Param("id") Long id);
}
```

---

## 5. 核心流程序列圖（Mermaid）

### 5.1 申請重設 `POST /api/auth/password/reset-request`

```mermaid
sequenceDiagram
    participant FE as 前端 /reset-password.html
    participant C as PasswordResetController
    participant S as PasswordResetServiceImpl
    participant RL as RateLimiterService
    participant DB as Repository
    participant M as Mailpit / SMTP

    FE->>C: POST /reset-request {email}
    C->>C: @Valid 驗證（格式）；解析 clientIp
    C->>S: requestReset(email, ip)
    S->>RL: checkResetRequest(ip, email)
    alt 超出限制
        RL-->>S: throw RateLimitExceededException(retryAfter)
        Note over C: GlobalExceptionHandler → 429 + Retry-After
    else 通過
        S->>DB: memberRepo.findByEmail(email)
        DB-->>S: Optional<Member>
        alt email 不存在 / status != ACTIVE
            S-->>S: 記錄 log（遮罩），直接 return（不建 token、不寄信）
        else email 有效
            S->>DB: tokenRepo.invalidateAllByMemberId(id)  (舊 token 立即失效)
            S->>S: rawToken=SecureRandom(32B) Base64URL; hash=sha256Hex(rawToken)
            S->>DB: tokenRepo.save(new Token(hash, expiredAt=now+30m, used=false))
            Note over S: @Transactional 僅涵蓋上述 DB 寫入
            S->>M: sendResetLink(email, baseUrl?token=rawToken) (afterCommit, 非同步, try/catch)
        end
        S-->>C: 正常回傳
        C-->>FE: 200 {success:true, message:"若該 Email 已註冊，重設密碼連結已寄送至您的信箱"}
    end
```

重點：
- **永遠回 200**（防列舉，AC-2）。
- 寄信失敗不影響回應（AC-13）。
- 舊 token 失效與新 token 寫入在同一交易；**寄信在交易提交後**（`TransactionSynchronizationManager` afterCommit）**且為非同步執行**，避免寄出未提交的連結，也避免從回應時間猜出 email 是否存在。
- 日誌只記事件 + 遮罩後 email，**不記 rawToken**（Q-15）。

### 5.2 執行重設 `POST /api/auth/password/reset`

```mermaid
sequenceDiagram
    participant FE as 前端 /reset-password.html
    participant C as PasswordResetController
    participant S as PasswordResetServiceImpl
    participant RL as RateLimiterService
    participant DB as Repository

    FE->>C: POST /reset {token, newPassword, confirmPassword}
    C->>C: @Valid 驗證；解析 clientIp
    C->>S: confirmReset(token, newPassword, confirmPassword, ip)
    S->>RL: checkResetConfirm(ip)
    alt 超出限制
        RL-->>S: throw RateLimitExceededException
    else
        S->>S: hash=sha256Hex(token)
        S->>DB: tokenRepo.findByTokenHash(hash)
        alt 不存在 / used / expired_at <= now
            S-->>S: throw InvalidTokenException
            Note over C: GlobalExceptionHandler → 410 Gone
        else token 有效
            S->>S: 檢查 newPassword == confirmPassword
            alt 不符
                S-->>S: throw PasswordMismatchException(confirmPassword)
                Note over C: → 400 欄位錯誤
            else 相符
                S->>S: encoded = passwordEncoder.encode(newPassword) (BCrypt cost=12)
                S->>DB: tokenRepo.markUsed(tokenId)
                alt 受影響行數 == 0（併發已被用）
                    S-->>S: throw InvalidTokenException (410)
                else == 1
                    S->>DB: member.passwordHash = encoded; memberRepo.save(member)
                    S-->>C: 成功
                    C-->>FE: 200 {success:true, message:"密碼重設成功，請使用新密碼登入"}
                end
            end
        end
    end
```

重點：
- `markUsed` 以 `UPDATE ... WHERE id=? AND used=false` 原子更新，天然解決併發（AC-15）。
- 先驗 token 再比對密碼，避免對無效 token 做 BCrypt（效能）。
- 全程在同一 `@Transactional` 內（`markUsed` + 更新密碼 + save）。

---

## 6. API 契約細節（規格未定的部分）

### 6.1 統一回應包裝 `ApiResponse<T>`

```java
public class ApiResponse<T> {
    private boolean success;
    private String message;
    private T data;                      // 成功時可為 null
    private Map<String, String> errors;  // 驗證/欄位錯誤才出現，否則為 null（序列化時可 @JsonInclude(NON_NULL)）

    public static <T> ApiResponse<T> ok(String message) { /* success=true */ }
    public static <T> ApiResponse<T> ok(String message, T data) { /* ... */ }
    public static ApiResponse<Void> fail(String message) { /* success=false */ }
    public static ApiResponse<Void> fail(String message, Map<String,String> errors) { /* ... */ }
    // getters
}
```

- 成功回應：`{ "success": true, "message": "...", "data": null }`
- 驗證失敗：`{ "success": false, "message": "驗證失敗", "errors": { "email": "Email 格式錯誤" } }`
- Controller 一律回 `ResponseEntity<ApiResponse<Void>>`。

### 6.2 全域例外處理 `GlobalExceptionHandler`（`@RestControllerAdvice`）

| 例外 | HTTP | 標頭 / 內容 |
|------|------|-------------|
| `MethodArgumentNotValidException` | 400 | `message="驗證失敗"`，`errors` = `field → defaultMessage` |
| `PasswordMismatchException` | 400 | `errors = { confirmPassword: "兩次輸入的密碼不一致" }` |
| `InvalidTokenException` | 410 | `message="重設連結無效或已過期，請重新申請"` |
| `RateLimitExceededException` | 429 | 設定 `Retry-After: <seconds>`；`message="請求過於頻繁，請稍後再試"` |
| `HttpMessageNotReadableException` | 400 | `message="請求格式錯誤"` |
| `Exception`（其他） | 500 | `message="系統錯誤"`；完整堆疊寫入 log（不含敏感資料） |

```java
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleValidation(MethodArgumentNotValidException ex) {
        // fieldErrors → Map<String,String>，回 400
    }

    @ExceptionHandler(InvalidTokenException.class)
    public ResponseEntity<ApiResponse<Void>> handleInvalidToken(InvalidTokenException ex) {
        // 410
    }

    @ExceptionHandler(RateLimitExceededException.class)
    public ResponseEntity<ApiResponse<Void>> handleRateLimit(RateLimitExceededException ex) {
        // 429 + Retry-After = ex.getRetryAfterSeconds()
    }

    // handlePasswordMismatch → 400、handleOthers → 500
}
```

> 驗證錯誤格式固定為 `errors` 物件（欄位 → 訊息），與規格 §4.1/§4.2 範例一致。

---

## 7. Service 介面與實作骨架

### 7.1 介面 `PasswordResetService`

```java
public interface PasswordResetService {

    /**
     * 申請重設密碼。
     * 不論 email 是否存在都正常返回（防列舉）；僅在 email 存在且狀態為 ACTIVE 時建立 token 並寄信。
     * 舊的未使用 token 會立即失效（used=true）。
     *
     * @param email    會員輸入的 email（已通過格式驗證）
     * @param clientIp 來源 IP（用於速率限制）
     * @throws RateLimitExceededException 超出速率限制
     */
    void requestReset(String email, String clientIp);

    /**
     * 以 token 執行密碼重設。
     * 驗證 token 存在、未過期、未使用；成功後更新 password_hash 並將 token 標記為已用。
     *
     * @param token           信中連結帶的明文 token
     * @param newPassword     新密碼
     * @param confirmPassword 確認密碼（需與 newPassword 相同）
     * @param clientIp        來源 IP（用於速率限制）
     * @throws InvalidTokenException         token 無效/過期/已用
     * @throws PasswordMismatchException     兩次密碼不一致
     * @throws RateLimitExceededException    超出速率限制
     */
    void confirmReset(String token, String newPassword, String confirmPassword, String clientIp);
}
```

### 7.2 實作 `PasswordResetServiceImpl` 關鍵邏輯（骨架）

```java
@Service
public class PasswordResetServiceImpl implements PasswordResetService {

    private final MemberRepository memberRepository;
    private final PasswordResetTokenRepository tokenRepository;
    private final RateLimiterService rateLimiter;
    private final PasswordResetMailSender mailSender;
    private final TokenGenerator tokenGenerator;
    private final PasswordEncoder passwordEncoder;
    private final AppProperties props;

    // 建構子注入（無 @Autowired 欄位注入）

    @Override
    @Transactional
    public void requestReset(String email, String clientIp) {
        rateLimiter.checkResetRequest(clientIp, email);                 // 可能在交易前即丟 429 → 見下方註記

        Optional<Member> found = memberRepository.findByEmail(email);
        if (!found.isPresent() || found.get().getStatus() != MemberStatus.ACTIVE) {
            log.info("password-reset requested for unknown/inactive email [{}]", mask(email));
            return;                                                     // 不建 token、不寄信
        }
        Member member = found.get();

        tokenRepository.invalidateAllByMemberId(member.getId());       // Q-9 舊 token 立即失效
        String rawToken = tokenGenerator.generateRawToken();
        String tokenHash = tokenGenerator.sha256Hex(rawToken);
        LocalDateTime expiredAt = LocalDateTime.now(ZoneOffset.UTC).plusMinutes(props.getTokenTtlMinutes());
        PasswordResetToken token = tokenRepository.save(
                new PasswordResetToken(member, tokenHash, expiredAt));

        String link = props.getFrontendBaseUrl() + "?token=" + rawToken;

        // 交易提交後才寄信；寄信交由獨立 bean PasswordResetMailSender 的 @Async 方法非同步執行（見 §7.3），
        // 避免回應時間洩漏 email 是否存在；寄信失敗只在該 bean 內記 log，不影響回應（AC-13）
        registerAfterCommit(() -> mailSender.sendResetLink(member.getEmail(), link));
    }

    @Override
    @Transactional
    public void confirmReset(String token, String newPassword, String confirmPassword, String clientIp) {
        rateLimiter.checkResetConfirm(clientIp);

        PasswordResetToken prt = tokenRepository.findByTokenHash(tokenGenerator.sha256Hex(token))
                .orElseThrow(InvalidTokenException::new);
        if (prt.isUsed() || prt.getExpiredAt().isBefore(LocalDateTime.now(ZoneOffset.UTC))) {
            throw new InvalidTokenException();
        }
        if (!newPassword.equals(confirmPassword)) {
            throw new PasswordMismatchException();                      // → 400 confirmPassword
        }

        int updated = tokenRepository.markUsed(prt.getId());
        if (updated == 0) {                                             // 併發：已被他人使用（AC-15）
            throw new InvalidTokenException();
        }
        prt.getMember().setPasswordHash(passwordEncoder.encode(newPassword));
        memberRepository.save(prt.getMember());
    }

    private String mask(String email) { /* a***@domain */ }
    // registerAfterCommit: TransactionSynchronizationManager.registerSynchronization(...)
    // 寄信不在本 service：由獨立 bean PasswordResetMailSender 的 @Async 方法負責（見 §7.3）
}
```

**交易邊界標註**
- `requestReset`：`@Transactional` 涵蓋「失效舊 token + 存新 token」；寄信於 `afterCommit` 呼叫**獨立 bean 的 `@Async` 方法**（`@EnableAsync` 啟用，見 §7.3）非同步執行（交易外），避免從回應時間猜出 email 是否存在。
- `confirmReset`：`@Transactional` 涵蓋「`markUsed` 原子更新 + 更新 `password_hash`」。
- 速率限制檢查可在交易外（建議在 service 方法最前面，`@Transactional` 內亦可，因僅為記憶體操作、無 DB）。若希望 429 完全不開啟交易，可將 rate check 抽到 controller 呼叫前的獨立方法；本設計採「service 入口檢查」以簡化。
- `@Transactional(readOnly = true)` 不適用此二方法（皆有寫入）。

### 7.3 非同步寄信（獨立 bean + `@EnableAsync`）

- 主應用程式（或獨立組態類別 `AsyncConfig`）加上 **`@EnableAsync`**，提供執行緒池（`ThreadPoolTaskExecutor`）。
- `@Async` 寄信方法放在**獨立的 bean** `PasswordResetMailSender`（不放在 `PasswordResetServiceImpl` 內），避免同類內部呼叫使 `@Async` 代理失效：

```java
@Component
public class PasswordResetMailSender {

    private final JavaMailSender mailSender;
    private final AppProperties props;

    @Async
    public void sendResetLink(String to, String resetLink) {
        try {
            SimpleMailMessage msg = new SimpleMailMessage();
            msg.setFrom(props.getMailFrom());
            msg.setTo(to);
            msg.setSubject(props.getMailSubject());
            msg.setText("請於 30 分鐘內點擊以下連結重設密碼：\n" + resetLink);  // 純文字信件；不含密碼、不含 token 明文以外的敏感資訊
            mailSender.send(msg);
        } catch (Exception e) {
            // 僅記 log（遮罩 to），不外拋——不影響 API 回應（AC-13）
        }
    }
}
```

- `PasswordResetServiceImpl` 於 `afterCommit` 呼叫 `mailSender.sendResetLink(...)`；實際寄送由 executor 執行緒執行。
- `@Async` 方法回傳 `void`，例外由方法內 catch 吞掉並記 log（不會傳播到呼叫端）。

---

## 8. Controller 實作骨架

```java
@RestController
@RequestMapping("/api/auth/password")
public class PasswordResetController {

    private final PasswordResetService passwordResetService;
    private final ClientIpResolver clientIpResolver;

    public PasswordResetController(PasswordResetService s, ClientIpResolver r) { /* ... */ }

    @PostMapping("/reset-request")
    public ResponseEntity<ApiResponse<Void>> requestReset(
            @Valid @RequestBody PasswordResetRequestDto dto,
            HttpServletRequest request) {

        passwordResetService.requestReset(dto.getEmail(), clientIpResolver.resolve(request));
        return ResponseEntity.ok(
                ApiResponse.ok("若該 Email 已註冊，重設密碼連結已寄送至您的信箱"));
    }

    @PostMapping("/reset")
    public ResponseEntity<ApiResponse<Void>> confirmReset(
            @Valid @RequestBody PasswordResetConfirmDto dto,
            HttpServletRequest request) {

        passwordResetService.confirmReset(
                dto.getToken(), dto.getNewPassword(), dto.getConfirmPassword(),
                clientIpResolver.resolve(request));
        return ResponseEntity.ok(
                ApiResponse.ok("密碼重設成功，請使用新密碼登入"));
    }
}
```

- Controller **不寫商業邏輯**：只做 DTO 驗證觸發（`@Valid`）、IP 解析、呼叫 service、包裝回應。
- DTO 驗證規則沿用規格 §4.3（`PasswordResetRequestDto` / `PasswordResetConfirmDto` 的 `@NotBlank/@Email/@Size/@Pattern`，見規格 §4.1、§4.2，不重複貼）。
- `ClientIpResolver.resolve(HttpServletRequest)`：優先取 `X-Forwarded-For` 第一個值，否則 `request.getRemoteAddr()`；抽成元件方便單元測試與未來反向代理調整。

---

## 9. 靜態前端頁面設計

檔案：`src/main/resources/static/reset-password.html`（Spring Boot 直接對外提供）。
頁面同時包含「申請」與「重設」兩個表單；若 URL 帶 `?token=` 則顯示重設表單，否則顯示申請表單。

結構（骨架，非完整實作）：

```html
<!DOCTYPE html>
<html lang="zh-Hant">
<head>
  <meta charset="UTF-8">
  <title>重設密碼</title>
  <!-- 內嵌 CSS：兩張卡片、訊息區（成功綠色 / 失敗紅色） -->
</head>
<body>
  <div id="msg" class="msg" hidden></div>

  <!-- 表單一：申請重設 -->
  <form id="requestForm">
    <h2>忘記密碼</h2>
    <input type="email" id="email" placeholder="請輸入註冊 Email" required maxlength="254">
    <button type="submit">寄送重設連結</button>
  </form>

  <!-- 表單二：執行重設（有 token 才顯示） -->
  <form id="resetForm" hidden>
    <h2>設定新密碼</h2>
    <input type="password" id="newPassword" placeholder="新密碼" minlength="8" maxlength="72" required>
    <input type="password" id="confirmPassword" placeholder="確認新密碼" minlength="8" maxlength="72" required>
    <button type="submit">重設密碼</button>
  </form>

  <script>
    // 1. 讀取 token 並清除 URL（history.replaceState），有 token 顯示 resetForm
    const params = new URLSearchParams(location.search);
    const token = params.get('token') || '';
    if (token) { history.replaceState({}, '', location.pathname); /* 顯示 resetForm */ }

    // 2. 申請表單：fetch POST /api/auth/password/reset-request {email}
    //    一律顯示後端 message（後端永遠 200，防列舉）
    // 3. 重設表單：fetch POST /api/auth/password/reset {token,newPassword,confirmPassword}
    //    200 → 顯示成功（Q-14：不跳登入頁）；400/410/429 → 顯示 message 或 errors.*
    // 4. 統一處理：response.ok ? json.data : (json.errors ? 拼接欄位錯誤 : json.message)
  </script>
</body>
</html>
```

- 直接顯示成功/失敗訊息，無登入頁跳轉（Q-14）。
- 前端不做密碼強度最終判定（交由後端 Bean Validation + service），僅以 `minlength/maxlength` 提供基本提示。
- 點擊連結後清除網址 token（`history.replaceState`），符合規格 §5.7。

---

## 10. 速率限制配置（Bucket4j 單機記憶體）

### 10.1 參數

| 維度 | Bucket key | capacity | 週期 | 對應規格 |
|------|-----------|----------|------|----------|
| 申請 / IP | `req:ip:<ip>` | 5 | 15 分鐘 | §5.6 AC-3 |
| 申請 / Email | `req:email:<email>` | 3 | 60 分鐘 | §5.6 AC-4 |
| 驗證 / IP | `confirm:ip:<ip>` | 20 | 15 分鐘 | §5.6 |

> Q-6 僅要求 IP / Email；規格 §5.6 的「全域 Token 驗證失敗 100 次/分鐘」屬選配告警，預設**不實作**（如需再加）。

### 10.2 元件 `RateLimiterService`

```java
@Component
public class RateLimiterService {

    private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();
    private final Bucket4jProperties props;   // 由 app.rate-limit.* 綁定

    public void checkResetRequest(String ip, String email) {
        consume("req:ip:" + ip,    props.getResetRequest().getIpCapacity(),
                props.getResetRequest().getIpPeriodMinutes());
        consume("req:email:" + normalize(email), props.getResetRequest().getEmailCapacity(),
                props.getResetRequest().getEmailPeriodMinutes());
    }

    public void checkResetConfirm(String ip) {
        consume("confirm:ip:" + ip, props.getReset().getIpCapacity(),
                props.getReset().getIpPeriodMinutes());
    }

    private void consume(String key, long capacity, long periodMinutes) {
        Bucket bucket = buckets.computeIfAbsent(key, k -> Bucket.builder()
                .addLimit(Bandwidth.classic(capacity,
                        Refill.greedy(capacity, Duration.ofMinutes(periodMinutes))))
                .build());
        ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(1);
        if (!probe.isConsumed()) {
            long retryAfter = Math.max(1, probe.getNanosToWaitForRefill() / 1_000_000_000L);
            throw new RateLimitExceededException(retryAfter);
        }
    }
    private String normalize(String email) { return email == null ? "" : email.trim().toLowerCase(); }
}
```

### 10.3 整合方式說明（為何不用 Filter）

- **Email 維度**需要請求 body 內的 `email`；Filter/Interceptor 在 body 尚未綁定時讀取 JSON 會破壞 `@RequestBody` 反序列化（stream 只能讀一次），實作成本高。
- 因此採 **Service 層整合**：Controller 解析 IP 後傳入 service，service 於入口呼叫 `RateLimiterService`。IP 抽取以 `ClientIpResolver` 元件封裝，維持 controller 薄。
- 若未來只需「純 IP 限流」的端點，可改用 `HandlerInterceptor` + `WebMvcConfigurer` 註冊（example 略），但本功能維持 service 層做法以一致性與可測試性為優先。

### 10.4 記憶體注意事項

- `ConcurrentHashMap` 會隨不同 IP/Email 成長，屬潛在記憶體風險。建議：(a) 定期清除（排程）；或 (b) 改用 Caffeine 快取（`expireAfterAccess`）承載 bucket。本次以簡單 Map 起步，於程式註解標註風險與後續優化點。

---

## 11. 測試策略與範例

依 CLAUDE.md 與本次決策：JUnit 5 + Mockito；Web 層 `@WebMvcTest`。**本次不使用 `@DataJpaTest`、不引入 H2**——所有單元測試不依賴資料庫，也**不可連這台 MySQL**。

### 11.1 Service 單元測試（Mock Repository / MailSender / RateLimiter / PasswordEncoder）

測試類別：`PasswordResetServiceImplTest`（`@ExtendWith(MockitoExtension.class)`）。
Mock：`MemberRepository`、`PasswordResetTokenRepository`、`RateLimiterService`、`PasswordResetMailSender`、`TokenGenerator`（可 mock 或半真）、`PasswordEncoder`；`AppProperties` 以真實物件設定值。

| AC | 測試重點 |
|----|----------|
| AC-1 | email 存在 → 驗證 `invalidateAllByMemberId` 被呼叫、`save` 收到 hash（非明文）、`expiredAt≈now+30m`、`used=false`、mail 被呼叫 |
| AC-2 | email 不存在 → `save` 與 mail **皆未**呼叫，方法正常返回 |
| AC-13 | `PasswordResetMailSender`（`@Async` 獨立 bean）丟例外 → 自行 catch 記 log，`requestReset` 不外拋 |
| AC-5 | token 有效 + 密碼相符 → `markUsed` 回 1、`passwordEncoder.encode` 被呼叫、member.passwordHash 更新 |
| AC-6/7 | `used=true` / `expiredAt` 已過 → `InvalidTokenException` |
| AC-8/14 | `findByTokenHash` 空 → `InvalidTokenException` |
| AC-9 | 兩次密碼不符 → `PasswordMismatchException`（且 `markUsed` 未被呼叫） |
| AC-15 | `markUsed` 回 0 → `InvalidTokenException`（模擬併發） |
| 429 | rateLimiter 丟 `RateLimitExceededException` → 對應 AC-3/AC-4 由 Controller 測試驗證 HTTP 429 |

> 註：`requestReset` 的寄信走 `afterCommit` + 獨立 bean 的 `@Async` 方法；純單元測試（無真實交易）以 Mockito 驗證「`mailSender.sendResetLink` 被以正確參數呼叫」即可，交易同步細節以薄封裝（`registerAfterCommit`）隔離。

### 11.2 Controller `@WebMvcTest`（mock Service）

測試類別：`PasswordResetControllerTest`，`@WebMvcTest(PasswordResetController.class)`，`@MockBean PasswordResetService`，`@Import(GlobalExceptionHandler.class)`（及必要的 `ClientIpResolver`）。

| 情境 | 期望 |
|------|------|
| 合法 email | 200，`jsonPath("$.success").value(true)`，service 被呼叫乙次（AC-1/AC-2 皆回 200） |
| email 格式錯誤 | 400，`$.errors.email` 存在 |
| service 拋 `InvalidTokenException` | 410，`$.message` 為統一訊息（AC-6/7/8/14） |
| service 拋 `RateLimitExceededException(retryAfter=60)` | 429，header `Retry-After: 60`（AC-3/AC-4） |
| 密碼不符 `PasswordMismatchException` | 400，`$.errors.confirmPassword` |
| 缺 token / 弱密碼 | 400，`$.errors` 含對應欄位 |

> `@WebMvcTest` 不會載入 JPA/DataSource；若 `ClientIpResolver` 為一般 `@Component` 需 `@Import` 或 `@MockBean`。

### 11.3 測試資料建構器

```java
public final class MemberTestBuilder {
    public static Member activeMember(String email) {
        return new Member(email, "$2a$12$exampleHash...", "tester"); // status=ACTIVE 預設
    }
    public static Member lockedMember(String email) { /* status=LOCKED */ }
}

public final class PasswordResetTokenTestBuilder {
    public static PasswordResetToken validToken(Member m, String tokenHash) {
        return new PasswordResetToken(m, tokenHash, LocalDateTime.now().plusMinutes(30)); // used=false
    }
    public static PasswordResetToken expiredToken(Member m, String tokenHash) { /* 已過期 */ }
    public static PasswordResetToken usedToken(Member m, String tokenHash) { /* used=true */ }
}
```

### 11.4 Repository 自訂查詢的測試方式

本次**不使用 `@DataJpaTest`、不引入 H2**；`invalidateAllByMemberId`、`markUsed` 等 JPQL 更新以 Mockito 驗證「被呼叫且回傳值被正確處理」，查詢本身正確性留待日後（若需）經同意的整合測試驗證。

### 11.5 指令

`./mvnw test`（專案規範）。

---

## 12. 安全性檢查清單（對應規格 §5 + 決策）

- [ ] Token 以 `SecureRandom` 產生 256-bit，Base64URL（43 字元）；DB 只存 `SHA-256` hex（§5.1 / Q-8）
- [ ] 一次性使用：`markUsed` 條件式更新，受影響 0 行視為無效（§5.2 / AC-15）
- [ ] 30 分鐘過期：查詢時檢查 `expired_at`（§5.3 / Q 決策）
- [ ] 防列舉：`/reset-request` 永遠 200，訊息一致；email 不存在/非 ACTIVE 不建 token、不寄信（§5.4 / AC-2）
- [ ] 寄信採 afterCommit + **`@Async`（獨立 bean、`@EnableAsync` 啟用）**執行，回應時間不洩漏 email 是否存在（決策 7 / §5.7 / §7.3）
- [ ] 密碼 BCrypt cost=12；不用 MD5/SHA 等快雜湊（§5.5 / Q-5）
- [ ] 速率限制：IP 5/15min、Email 3/60min、驗證 IP 20/15min，429 帶 `Retry-After`（§5.6 / Q-6）
- [ ] 信件僅含重設連結，不含 token 明文以外的敏感資訊、不含密碼（§5.7 / Q-9）
- [ ] 前端點擊後清除網址 token（`history.replaceState`）（§5.7）
- [ ] 日誌**不記錄** token 與密碼；email 遮罩；僅記事件與計數（Q-15）
- [ ] 無登入系統，故無 Session/Refresh Token 需撤銷（Q-7 / Q-11）
- [ ] 輸入一律 Bean Validation；DTO 進出，不回傳 Entity（CLAUDE.md）
- [ ] 例外統一由 `@RestControllerAdvice` 處理，不洩漏內部細節（CLAUDE.md）
- [ ] 未引入 `spring-boot-starter-security`，不啟用預設登入頁/CSRF（Q-7，降低相容負擔）

---

## 13. 部署 / 啟動注意事項

### 13.1 本機信件服務 Mailpit

```bash
docker run -d --name mailpit -p 1025:1025 -p 8025:8025 axllent/mailpit
```
- SMTP：`localhost:1025`（應用程式寄信）
- Web UI：http://localhost:8025（查看收到的重設信）
- 正式環境以 `SPRING_MAIL_*` 環境變數覆寫，**不修改正式設定/密鑰**（CLAUDE.md）。

### 13.2 MySQL 連線（只使用 `facebookpage_dev`）
- 環境變數：`DB_URL`、`DB_USERNAME`、`DB_PASSWORD`（設定檔只寫佔位符，**不可寫入或印出實際密碼**）。
- `DB_URL` 必須指向 `facebookpage_dev`，例：`jdbc:mysql://<host>:3306/facebookpage_dev?useSSL=false&serverTimezone=UTC`（時間統一由程式以 UTC 處理）。
- ⚠️ 任何建表、改表、刪除都要先經人工同意；**啟動應用會觸發 Flyway，執行前必須先取得同意**。
- 本機開發建議以 `--spring.profiles.active=local` 啟動（載入 `LocalMemberSeeder` 測試會員）。

### 13.3 Flyway 執行時機
- 首次啟動時 `spring.flyway.enabled=true` 會自動套用 `V1__init_member_and_reset_token.sql`（前提：資料庫為空）。
- ⚠️ 依 CLAUDE.md，**任何建表、改表、刪除都要先經人工同意**；請先審 `V1__` 腳本，核准後才可啟動應用（或 `./mvnw flyway:migrate` 手動執行）——**啟動應用會觸發 Flyway，執行前必須先問我**。
- `spring.jpa.hibernate.ddl-auto=validate`：確保後續 Entity 與 schema 不一致時於啟動即報錯。

### 13.4 環境變數清單

| 變數 | 用途 | 本機預設 |
|------|------|----------|
| `DB_URL` | MySQL 連線 URL（**必須指向 `facebookpage_dev`**） | 無預設，必須提供 |
| `DB_USERNAME` | DB 帳號 | 無預設，必須提供 |
| `DB_PASSWORD` | DB 密碼（不可寫入設定檔或日誌） | 無預設，必須提供 |
| `LOCAL_TEST_MEMBER_EMAIL` | local profile 測試會員 email（`LocalMemberSeeder`） | 未設定則略過 seeder |
| `SPRING_MAIL_HOST` | SMTP host | `localhost` |
| `SPRING_MAIL_PORT` | SMTP port | `1025` |
| `SPRING_MAIL_USERNAME` | SMTP 帳號（Mailpit 空） | 空 |
| `SPRING_MAIL_PASSWORD` | SMTP 密碼（Mailpit 空） | 空 |
| `SPRING_MAIL_SMTP_AUTH` | 是否 SMTP AUTH | `false` |
| `SPRING_MAIL_STARTTLS` | 是否 STARTTLS | `false` |
| `APP_FRONTEND_BASE_URL` | 重設頁基底 URL（連結前綴） | `http://localhost:8080/reset-password.html` |
| `APP_MAIL_FROM` | 寄件者位址 | `no-reply@example.com` |

### 13.5 其他
- **不引入 H2、不使用 `@DataJpaTest`**；單元測試僅 Mockito + `@WebMvcTest`，**不可連這台 MySQL `facebookpage_dev`**。
- MySQL driver 為 `runtime` scope，啟動前確認 `mvn` 已下載依賴。

---

## 14. 相容性風險

| 風險 | 說明 | 對策 |
|------|------|------|
| Bucket4j 版本 | 8.x 需 Java 17 / Boot 3；本專案 Java 8 + Boot 2.7 | 固定 `bucket4j-core:7.x`（7.6.0） |
| Validation 缺依賴 | Boot 2.3+ web starter 不含 validation，`@Valid` 會靜默失效 | 明確加 `spring-boot-starter-validation` |
| Spring Security 誤啟用 | 引入 `starter-security` 會自動開啟登入頁/CSRF，干擾現有 API | 僅引入 `spring-security-crypto` |
| Flyway / MySQL 相容 | Flyway 8.2+ 將 MySQL 支援拆至 `flyway-mysql` 模組，缺漏會在 migrate 時報錯 | 加入 `flyway-mysql`（Boot 2.7 BOM 管理，8.5.x） |
| MySQL driver 版本 | Boot 2.7 BOM 管理 `mysql:mysql-connector-java` 8.0.x（相容 MySQL 5.7 / 8.0） | 由 parent 管理版本，勿自行指定 |
| 測試誤連正式 DB | 測試若連到正式 datasource 會寫入 `facebookpage_dev` | **不使用 `@DataJpaTest`、不引入 H2**；單元測試僅 Mockito + `@WebMvcTest`，不載入 DataSource |
| TIMESTAMP 自動更新 | 部分 MySQL 設定（`explicit_defaults_for_timestamp=OFF`）會自動更新 TIMESTAMP 欄位 | 時間欄位用 **`DATETIME`**；時間值由程式以 UTC 寫入（§4 / §6.3） |
| `token_hash` 型別驗證 | `CHAR` vs `VARCHAR` 在 `ddl-auto=validate` 判定不一致 | 用 `VARCHAR(64)`；`updated_at` 由 `@PreUpdate` 維護 |
| 既有 CommandLineRunner | 新增 DataSource 不影響既有 `TestService`/`FacebookBotService`，但其啟動即外呼 FB/測試 API 為既有行為 | 不改動；如需可加 profile 停用（非本功能範圍） |
| 記憶體限流桶成長 | `ConcurrentHashMap` 隨 IP 累積 | 定期清理或改 Caffeine（後續優化） |
| 交易與寄信順序 | 交易內寄信會寄出未提交連結 | 寄信改 `afterCommit` |

---

## 15. 任務清單（給 developer，依序可編譯）

1. **pom 依賴**：加入 validation、data-jpa、mail、security-crypto、flyway-core、flyway-mysql、mysql-connector-java（runtime）、bucket4j-core（§1）；**不引入 h2**。
2. **設定**：application.properties 新增 datasource（`${DB_URL}` 等佔位符，不寫入密碼）/JPA/Flyway/Mail/自訂/rate-limit 段落（§2）。
3. **Migration**：`db/migration/V1__init_member_and_reset_token.sql`（MySQL 語法；★待人工同意，**啟動應用觸發 Flyway 前必須先問**）。
4. **domain**：`Member`、`MemberStatus`、`PasswordResetToken`（含 `@PrePersist/@PreUpdate`、equals/hashCode）。
5. **repository**：`MemberRepository`、`PasswordResetTokenRepository`（含 `invalidateAllByMemberId`、`markUsed`）。
6. **config**：`AppProperties`（`@ConfigurationProperties("app.password-reset")`）、`Bucket4jProperties`（`app.rate-limit.*`）、`PasswordEncoderConfig`（`BCryptPasswordEncoder(12)`）、`AsyncConfig`（**`@EnableAsync`** + `ThreadPoolTaskExecutor`）。
7. **元件**：`TokenGenerator`（SecureRandom + SHA-256）、`ClientIpResolver`、`RateLimiterService`、`PasswordResetMailSender`（**獨立 bean，`@Async sendResetLink`**，搭配 `@EnableAsync`，見 §7.3）。
8. **dto**：`PasswordResetRequestDto`、`PasswordResetConfirmDto`（Bean Validation 依規格 §4.3）、`ApiResponse<T>`。
9. **exception**：`GlobalExceptionHandler`、`InvalidTokenException`、`RateLimitExceededException`、`PasswordMismatchException`。
10. **service**：`PasswordResetService` 介面 + `PasswordResetServiceImpl`（`@Transactional` 邊界依 §7）。
11. **controller**：`PasswordResetController`（§8）。
12. **靜態頁**：`static/reset-password.html`（§9）。
13. **測試會員 seeder**：`LocalMemberSeeder`（`@Profile("local")` 的 `CommandLineRunner`，不存在才建立），email 由環境變數 `LOCAL_TEST_MEMBER_EMAIL` 讀取；不做 dev-seed 端點、不用 `data.sql`。
14. **測試**：Service 單元測試（Mockito）、Controller `@WebMvcTest`、測試建構器；**不使用 `@DataJpaTest`、不引入 H2**，**不連這台 MySQL**（§11）。
15. 執行 `./mvnw test`，確保 AC 對應測試皆綠；**測試不可連這台 MySQL**。

---

## 16. 決策紀錄（原「待確認事項」已全部定案，2026-12-25）

| # | 事項 | 決策 |
|---|------|------|
| 1 | 會員資料如何建立？ | `@Profile("local")` 的 `CommandLineRunner`（`LocalMemberSeeder`）建立測試會員（不存在才建立），email 從環境變數 `LOCAL_TEST_MEMBER_EMAIL` 讀取；**不做** dev-seed 端點，**不用** `data.sql`。正式上線時會員由何系統寫入，非本功能範圍 |
| 2 | Bucket4j 版本 | `bucket4j-core:7.6.0`（Java 8 相容），以 Maven 實際解析結果為準 |
| 3 | 「新密碼不得與舊密碼相同」 | **不實作** |
| 4 | 全域 Token 驗證失敗 100/min 告警 | **不實作** |
| 5 | `APP_FRONTEND_BASE_URL` | 本機 `http://localhost:8080`（重設頁由本服務提供：`http://localhost:8080/reset-password.html`） |
| 6 | 寄件者 `from` 與信件格式 | 預設 `no-reply@example.com`，可用環境變數覆蓋；**純文字**信件 |
| 7 | `afterCommit` 寄信 | **保留 afterCommit，寄信改為非同步（async）**：`@EnableAsync` 啟用、`@Async` 方法放在**獨立 bean**（`PasswordResetMailSender`，見 §7.3），避免從回應時間猜出 email 是否存在 |
| 8 | 時間欄位型別 | **`DATETIME`**（非 `TIMESTAMP`），避免部分 MySQL 設定下 TIMESTAMP 欄位被自動更新；時間統一由**程式以 UTC** 處理 |
| 9 | 單元測試 | 僅 Mockito + `@WebMvcTest`；**不使用 H2、不使用 `@DataJpaTest`**，不連這台 MySQL |
| 10 | 非同步組態 | **`@EnableAsync`**；`@Async` 寄信方法放在**獨立的 bean** |

---

## 17. 版本記錄

| 版本 | 日期 | 作者 | 變更摘要 |
|------|------|------|----------|
| 1.0 | 2025-XX-XX | Architect | 依 spec + Q-1~Q-15 產出設計骨架 |
| 1.1 | 2026-12-25 | Architect | 資料庫 H2 → MySQL（`facebookpage_dev`、`DB_URL`/`DB_USERNAME`/`DB_PASSWORD` 環境變數連線、Flyway MySQL 語法、執行前人工同意）；H2 改 test scope；測試會員改 `@Profile("local")` seeder；寄信改非同步；原待確認事項全數定案 |
| 1.2 | 2026-12-25 | Architect | 時間欄位 TIMESTAMP → **DATETIME**（時間統一由程式以 UTC 處理）；**移除 H2 與 `@DataJpaTest`**（單元測試僅 Mockito + `@WebMvcTest`）；新增 §7.3：**`@EnableAsync`** 且 `@Async` 寄信方法放在獨立 bean |
