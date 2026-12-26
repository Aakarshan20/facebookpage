Facebook 粉絲專頁自動化排程 API 系統

本專案為粉絲專頁自動化系統的發文端核心（Spring Boot）。透過整合 Meta Graph API 與本地排程邏輯，實現不重啟伺服器即可隨時手動觸發「排程貼文」與「查詢現有排程貼文」的功能。
🚀 快速開始
1. 環境設定

先將 src/main/resources/.application.properties 複製一份 並改名為 application.properties

確認 src/main/resources/application.properties 已正確配置以下參數：
Properties

# 伺服器埠號（預設為 8080）
server.port=8080

# Facebook 粉絲專頁配置
facebook.page-id=你的_PAGE_ID
facebook.page-access-token=你的_PAGE_ACCESS_TOKEN

    ⚠️ 注意：facebook.page-access-token 必須是具備 pages_manage_posts 與 pages_read_engagement 權限的 Page Access Token（粉絲專頁權杖），切勿填成 User Token。

2. 啟動專案

在 IntelliJ IDEA 中點擊 FacebookapiApplication 旁的綠色三角形啟動服務。
🛣️ API 介面與測試指令

為了避免頻繁重啟 Spring Boot 造成資源耗損，系統提供 HTTP 介面供開發者隨時透過命令列（Command Line）進行即時測試。
1. 觸發自動排程發文

    功能： 讀取下一張待發布圖片資訊，並向 Facebook API 發送排程貼文請求。

    路由： POST /api/fb/publish

    PowerShell 測試指令：
    PowerShell

    Invoke-RestMethod -Method Post -Uri http://localhost:8080/api/fb/publish

    Git Bash / Linux cURL 測試指令：
    Bash

    curl -X POST http://localhost:8080/api/fb/publish

    預期回傳： "發送請求完成！請看 IDE 控制台日誌。"（詳細回應請至 IDE Console 控制台查看日誌）

2. 查詢目前已排程的文章清單

    功能： 向 Facebook 查詢目前粉專後台「已排程但尚未發布」的所有貼文列表、排程時間戳記與內容。

    路由： GET /api/fb/scheduledList

    PowerShell 測試指令：
    PowerShell

    Invoke-RestMethod -Method Get -Uri http://localhost:8080/api/fb/scheduledList

    Git Bash / Linux cURL 測試指令：
    Bash

    curl http://localhost:8080/api/fb/scheduledList

    預期回傳： "查詢完成！請看 IDE 控制台日誌。"

🪵 控制台日誌說明 (IDE Console)

當你透過上述指令觸發 GET /api/fb/scheduledList 查詢時，請回到 IntelliJ IDEA 的 Console 視窗，系統會印出格式如下的 Facebook 原生 JSON 資料：
JSON

====== 目前已排程文章清單 ======
{
  "data": [
    {
      "id": "1234567890_987654321",
      "message": "這是透過自動化系統排程發送的貼文！",
      "scheduled_publish_time": 1777694400
    }
  ]
}
================================

    💡 提示： 如果 data 欄位顯示為空陣列 []，代表目前後台沒有任何排程中的貼文。

🛠️ 常見錯誤排查 (Troubleshooting)

    錯誤 403 Forbidden (#200)：
    代表你的 Token 權限不足，或者不小心把 page-id 填成了「社團（Group）ID」或「個人用戶 ID」。請至 Meta 權杖檢查器確認 Scopes 包含 pages_manage_posts。

    錯誤 400 Bad Request (Invalid OAuth token)：
    Token 格式錯誤或已過期。請確認 application.properties 裡的 Token 前後沒有夾帶到無形空格，且必須是未經過手動 URL Encode 的原始字串。

    PowerShell 找不到 -X 參數：
    Windows 預設的 curl 是 Invoke-WebRequest 的別名。請務必使用本文件提供之 Invoke-RestMethod 指令，或改用 curl.exe -X POST ...

---

## 🔐 Email 重設密碼功能（多 AI Agent 開發）

> 本功能僅存在於 `cc-agent` 分支，為多 Agent 開發流程的練習成果，尚未用於正式環境。

### 功能

* 重設連結 30 分鐘內有效，且只能使用一次
* 密碼以 BCrypt 儲存，token 只存 SHA-256 雜湊值
* 申請時不透露 email 是否存在
* IP 與 email 限流、非同步寄信

### 1. 環境設定

需要 Java 8、MySQL 與 [Mailpit](https://github.com/axllent/mailpit)（本機收信測試）。

先建立開發用資料庫：

```sql
CREATE DATABASE facebookpage_dev CHARACTER SET utf8mb4;
```

參照 `src/main/resources/application.properties.example`，將新增設定加入 `application.properties`。

在 IntelliJ 的 Run Configuration 設定環境變數，Active profile 填 `local`：

| 變數 | 說明 |
|---|---|
| `DB_URL` | 例如 `jdbc:mysql://localhost:3306/facebookpage_dev?serverTimezone=UTC` |
| `DB_USERNAME` / `DB_PASSWORD` | 資料庫帳號密碼 |
| `LOCAL_TEST_MEMBER_EMAIL` | 本機測試會員 email |
| `LOCAL_TEST_MEMBER_PASSWORD` | 本機測試會員密碼 |

> ⚠️ 啟動時 Flyway 會建立資料表；**自動發文排程也會一併執行**，啟動前請確認 `todo` 資料夾內容。

### 2. 使用方式

啟動 Mailpit 與專案後，開啟 `http://localhost:8080/reset-password.html` 申請重設，到 `http://localhost:8025` 收信。

| 方法 | 路由 | 參數 (JSON) |
|---|---|---|
| POST | `/api/auth/password/reset-request` | `email` |
| POST | `/api/auth/password/reset` | `token`、`newPassword`、`confirmPassword` |

### 3. 多 Agent 開發流程

使用 Claude Code（模型：`openrouter/free`），設定檔位於 `.claude/`。

| Agent | 職責 |
|---|---|
| analyst | 分析需求、列出待確認問題 |
| architect | 架構設計與任務拆解 |
| developer | 實作 |
| tester | 依驗收條件測試 |
| reviewer | 程式審查 |

流程：需求分析 → 人工確認 → 設計 → 人工同意 → 開發 → 測試 → 本機實測 → push。
實際操作時主要啟用 analyst 與 architect，後續因免費額度限制由主 Agent 完成。

規格與設計文件：`docs/specs/password-reset.md`、`docs/design/password-reset-design.md`

### 4. 開發心得

* Agent 回報完成後仍需人工驗證：曾出現依賴座標錯誤、缺少 import、測試寫錯。
* 單元測試通過不代表功能正常：`LazyInitializationException` 是實際操作才發現的。
* 小需求不必啟用多個 Agent，可節省時間與額度。

### 5. 上線前待辦

* 正式 MySQL 與寄信服務
* 會員資料來源（目前無註冊功能）
* 反向代理環境下的限流設定
* 含資料庫的整合測試
