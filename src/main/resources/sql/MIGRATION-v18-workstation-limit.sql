-- Batch BM（schema v18）：租戶工作站併發連線上限的帳套內唯讀鏡像。
-- 權威值由系統管理員於系統伺服器 sys_tenants.workstation_limit 設定，
-- 經系統連結心跳下發；客戶伺服器快取於 tenant_auth.db
-- workstation_limit_cache（執行點）並鏡像至本表供帳套內稽核查閱。
-- 租戶管理員唯讀、會計管理員無權修改；0 = 不限。
-- 角色值遷移（users.role ADMIN -> ACCOUNTING_ADMIN，新增 TENANT_ADMIN）
-- 於 AuthService.initDb 對 user_auth.db 執行（該庫獨立於帳套 schema
-- 版本），不在本檔。
CREATE TABLE IF NOT EXISTS tenant_workstation_limits (
    tenant_id TEXT PRIMARY KEY NOT NULL,
    max_workstations INTEGER NOT NULL DEFAULT 0 CHECK (max_workstations >= 0),
    source TEXT NOT NULL DEFAULT 'system-link',
    updated_at TEXT NOT NULL DEFAULT (datetime('now'))
);
