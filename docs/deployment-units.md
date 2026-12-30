# 五個部署單元（Batch AZ）

同一 codebase 拆成五個可獨立啟動的部署單元，外加既有桌面單機版。
每單元有獨立入口類別、fat jar classifier 與啟動腳本；`Launcher`
亦可依第一參數分派（`java -jar accountant-ledger-1.0.0.jar <unit>`）。

## 單元一覽

| 單元 | 入口類別 | fat jar | 腳本 | 型態 |
|---|---|---|---|---|
| 系統server | `com.ledger.net.SystemServerMain` | `...-system-server.jar` | `run-system-server.bat/.sh` | headless |
| 系統後台 | `com.ledger.net.SystemAdminApp` | `...-system-admin.jar` | `run-system-admin.bat/.sh` | JavaFX |
| 客戶伺服器 | `com.ledger.net.CustomerServerMain` | `...-customer-server.jar` | `run-customer-server.bat/.sh` | headless |
| 客戶伺服器後台 | `com.ledger.net.CustomerAdminApp` | `...-customer-admin.jar` | `run-customer-admin.bat/.sh` | JavaFX |
| 工作站 | `com.ledger.net.RemoteWorkstationApp` | `...-workstation.jar` | `run-workstation.bat/.sh` | JavaFX |
| 桌面單機版（既有） | `com.ledger.App`（經 `Launcher`） | `accountant-ledger-1.0.0.jar` | `run.bat` | JavaFX＋本機 DB |

打包：`mvn -Prelease package`（shade，Main-Class 為
`com.ledger.launch.*Launcher` wrapper，因 fat jar 主類別不得繼承
JavaFX Application）。jpackage 可再以各 jar 為輸入製作安裝包。

## 部署拓撲與啟動順序

```
工作站 ──┐
客戶伺服器後台 ──┼─ TLS（TOFU 指紋釘選）─ 客戶伺服器 ── 心跳/更新檢查 ── 系統server
系統後台 ─────────────────────────────── TLS ────────────────────────┘
```

1. **系統server**（先啟動）：租戶授權狀態／工作站上限、版本發布、
   節點心跳。帳務資料絕不上系統server（邊界寫死）。
2. **系統後台**（系統管理員 SYSTEM_ADMIN）：建立／停用租戶、設定
   租戶工作站併發上限（0＝不限，預設不限）、核發節點 token、
   發布簽章更新包；不管人員帳號與租戶個人授權。
3. **客戶伺服器**：帳套 DB（SQLite）與全部帳務 service 所在；
   設定系統連結環境變數後每 60 秒心跳回報租戶／版本。
4. **客戶伺服器後台／工作站**：經 socket 連客戶伺服器；首次連線
   核對憑證指紋並釘選（`~/.ledger_security`），變更即拒絕。

預設埠：客戶伺服器 8443、系統server 8444；兩 server 預設綁
loopback `::1`（fail-safe），區網部署以 bind 參數／環境變數指定。

## 環境變數（密碼／token 不入命令列、不入 log）

系統server（`run-system-server`，預設參數 `8444 data/system.db data/system-server.p12`）：

| 變數 | 用途 |
|---|---|
| `LEDGER_SYSTEM_KEYSTORE_PASSWORD` | TLS keystore 密碼（必填） |
| `LEDGER_SYSTEM_ADMIN_USER` / `LEDGER_SYSTEM_ADMIN_PASSWORD` | 初始系統管理員（僅首次建立） |
| `LEDGER_RELEASE_PUBLIC_KEY` | 更新包 Ed25519 驗證公鑰 Base64（必填；`SystemServerMain --gen-release-key` 產生金鑰對，私鑰離線保管） |
| `LEDGER_SYSTEM_BIND` | 綁定位址（預設 `::1`） |

客戶伺服器（`run-customer-server`，預設參數 `8443 data/ledger.db data/customer-server.p12`）：

| 變數 | 用途 |
|---|---|
| `LEDGER_SERVER_KEYSTORE_PASSWORD` | TLS keystore 密碼（必填） |
| `LEDGER_SERVER_BIND` | 綁定位址（預設 `::1`） |
| `LEDGER_SYSTEM_HOST` / `LEDGER_SYSTEM_PORT` | 系統server 位址／埠（預設 8444） |
| `LEDGER_TENANT_ID` / `LEDGER_NODE_TOKEN` | 租戶識別／系統後台核發的節點 token |
| `LEDGER_CURRENT_VERSION` | 目前版本（預設 1.0.0） |

系統連結四項（host／tenant／token）齊備才啟用心跳；系統server
憑證指紋首次自動釘選並印於主控台，須與系統server 顯示核對，
變更即拒絕連線。

## 客戶伺服器後台功能

經 socket 操作（不直連 DB，角色由伺服器強制，Batch BM 三層
分離、頁籤依登入角色顯示）：伺服器資訊（bind／埠／指紋／連線數／
帳套檔名）、工作站連線清單（租戶管理員／CHECKER）與強制登出
（租戶管理員）、使用者管理（會計管理員）、本地帳套授權（租戶
管理員）、備份狀態（會計管理員／CHECKER）與觸發備份（CHECKER）、
系統連結狀態（租戶授權／工作站上限唯讀與目前連線數／目前與最新
版本／最近心跳，唯讀快取呈現）。

工作站上限由系統管理員於系統後台設定，經心跳下發客戶伺服器
快取執行：達上限拒絕新登入（ERR 2005）不踢既有連線，調降僅擋
新登入；桌面單機不執行。首位租戶管理員於客戶伺服器主機本機
建立：設定 `LEDGER_NODE_TOKEN` 與 `LEDGER_TENANT_ADMIN_PASSWORD`
後以客戶伺服器入口參數 `--create-tenant-admin <帳號>` 執行
（僅尚無租戶管理員時允許，不經 socket 暴露）；桌面單機版同參數
本機建立（不需節點 token）。
bind／port 為啟動參數，後台僅呈現實際綁定值，修改須調整
腳本／環境變數後重啟伺服器。

## 邊界揭露（Batch BB 物理隔離）

五單元共用同一 codebase，但 release 打包以 shade filters／
artifactSet 物理隔離各 fat jar 內容：工作站與兩後台只含
socket client 與 GUI 類別（無 service／dao／config／controller、
無 SQL 資源、無 SQLite／POI 相依）；系統server 只含租戶／
更新邏輯（無帳務 service／dao／model／policy、無 JavaFX）；
客戶伺服器含帳務核心（無 GUI controller／JavaFX／系統server
類別）；桌面版含本機 GUI 與核心（無 socket 伺服器類別）。
CI package job 逐 jar 驗證不含禁止套件。程式路徑邊界如下：工作站與
兩後台僅經 socket client 連伺服器（不直連 DB、不持有業務
規則、角色由伺服器強制）；系統server 不載入帳務邏輯、不接收
帳務資料；帳套 DB 與金鑰僅在客戶伺服器。部署時請以檔案權限
與網路區隔補強（例如工作站機器不放置帳套 DB 與 keystore）。

> Batch BI：快照推送不保留 `run-*.sh` 執行權限（遠端 644）。首次請以 `sh run-<unit>.sh` 啟動，腳本會自癒同目錄 `run-*.sh` 的 +x，之後可直接 `./run-<unit>.sh`；CI 亦有 chmod 自癒與語法檢查 step。

> Batch BK：六支 `.bat`（`run.bat`＋五單元）為純 ASCII＋CRLF，`.gitattributes` 鎖定 `*.bat eol=crlf`／`*.sh eol=lf`。cmd.exe 會誤解析 UTF-8 中文／LF-only 的 batch 檔（2026-12-30 實機：GitHub ZIP 的 `run.bat` 殘段被當命令執行）；編輯 `.bat` 時勿加入非 ASCII 字元或改成 LF 換行，`BatchBkTest` 會把關。啟動失敗時腳本 `pause` 留住錯誤畫面。
