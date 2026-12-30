package com.ledger.net;

import com.ledger.config.DbManager;
import com.ledger.config.SessionContext;
import com.ledger.config.TenantSecurityService;
import com.ledger.exception.BusinessException;
import com.ledger.model.OperatorRole;
import com.ledger.service.AuthService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.KeyPairGenerator;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Batch BM：三層管理員分離（系統管理員／租戶管理員／會計管理員）＋
 * 租戶工作站併發上限（系統管理員設定、經心跳下發、客戶伺服器執行）。
 * 遷移基準為 BL tip f1e83cf（schema v17、舊 ADMIN 角色）。
 */
public class BatchBmTest {

    private static final String TEST_DB_PATH = "data/test_batch_bm.db";
    private static final String SYS_DB = "data/test_bm_system.db";
    private static final Path KEYSTORE = Paths.get("data/test_bm_keystore.p12");
    private static final Path GRACE_FILE = Paths.get("data/test_bm_grace.txt");
    private static final char[] KS_PW = "bm-test-password".toCharArray();

    private CustomerServer server;
    private SystemServer systemServer;
    private int port;
    private int systemPort;
    private String fingerprint;

    @BeforeEach
    void setUp() throws Exception {
        DbManager.closeCurrent();
        for (String suffix : new String[]{"", "-wal", "-shm"}) {
            Files.deleteIfExists(Paths.get(TEST_DB_PATH + suffix));
        }
        Files.deleteIfExists(Paths.get(SYS_DB));
        Files.deleteIfExists(KEYSTORE);
        Files.deleteIfExists(GRACE_FILE);
        SessionContext.clear();
        System.setProperty("ledger.test", "true");
        SessionContext.enableTestIdentityProvider("Amy");
        DbManager.switchDatabase(TEST_DB_PATH);
        TenantSecurityService.initDb();

        AuthService auth = new AuthService();
        ensureUser(auth, "bm_maker", "BmMaker123", OperatorRole.MAKER);
        ensureUser(auth, "bm_checker", "BmChecker123", OperatorRole.CHECKER);
        ensureUser(auth, "bm_auditor", "BmAuditor123", OperatorRole.AUDITOR);
        SessionContext.clear();

        TlsSupport.ensureSelfSignedKeyStore(KEYSTORE, KS_PW);
        fingerprint = TlsSupport.keyStoreFingerprint(KEYSTORE, KS_PW);
        server = new CustomerServer(TlsSupport.serverContext(KEYSTORE, KS_PW), TEST_DB_PATH);
        port = server.start(0);
    }

    @AfterEach
    void tearDown() {
        if (server != null) server.close();
        if (systemServer != null) systemServer.close();
        SessionContext.clear();
    }

    private static void ensureUser(AuthService auth, String user, String pw, OperatorRole role) {
        try {
            auth.createUser(user, pw, user + " (BM 測試)", role, "admin");
        } catch (BusinessException e) {
            auth.resetPassword(user, pw, "admin");
            auth.setEnabled(user, true, "admin");
        }
    }

    private WorkstationClient connect() throws Exception {
        return WorkstationClient.connect("::1", port, fp -> fp.equals(fingerprint));
    }

    private void startSystemServer() throws Exception {
        var keyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        systemServer = new SystemServer(TlsSupport.serverContext(KEYSTORE, KS_PW),
                SYS_DB, keyPair.getPublic(), "sysadmin", "SysAdmin123");
        systemPort = systemServer.start(0);
    }

    private WorkstationClient connectSystem() throws Exception {
        return WorkstationClient.connect("::1", systemPort, fp -> fp.equals(fingerprint));
    }

    @Test
    @DisplayName("BM01: 角色分離（service 層）— 會計管理員不得管租戶、租戶管理員不得管人員、互不能建管理員")
    void bm01_roleSeparationService() {
        AuthService auth = new AuthService();
        // DEMO 種子：admin＝會計管理員、tenantadmin＝租戶管理員
        assertEquals(OperatorRole.ACCOUNTING_ADMIN, auth.getAccount("Admin").role());
        assertEquals(OperatorRole.TENANT_ADMIN, auth.getAccount("TenantAdmin").role());
        assertTrue(auth.isAccountingAdmin("Admin"));
        assertTrue(auth.isTenantAdmin("TenantAdmin"));
        assertTrue(auth.isCustomerAdmin("Admin"));
        assertTrue(auth.isCustomerAdmin("TenantAdmin"));

        SessionContext.clear();
        // 會計管理員不得管租戶授權
        assertThrows(Exception.class,
                () -> TenantSecurityService.grantUser("amy", "demo", "Admin"));
        assertThrows(Exception.class,
                () -> TenantSecurityService.listAllUserGrants("Admin"));
        assertThrows(Exception.class,
                () -> TenantSecurityService.cleanupLegacyTestTenants("Admin"));
        // 租戶管理員不得管人員
        assertThrows(BusinessException.class, () -> auth.createUser(
                "bm_newbie", "BmNewbie123", "x", OperatorRole.MAKER, "tenantadmin"));
        assertThrows(BusinessException.class,
                () -> auth.setEnabled("bm_maker", false, "tenantadmin"));
        assertThrows(BusinessException.class,
                () -> auth.resetPassword("bm_maker", "BmMaker456", "tenantadmin"));
        // 兩者皆不能建立任何管理員角色
        assertThrows(BusinessException.class, () -> auth.createUser(
                "bm_ta2", "BmTa2123", "x", OperatorRole.TENANT_ADMIN, "admin"));
        assertThrows(BusinessException.class, () -> auth.createUser(
                "bm_aa2", "BmAa2123", "x", OperatorRole.ACCOUNTING_ADMIN, "admin"));
        // 會計管理員不得停用／重設租戶管理員（防跨層接管）
        assertThrows(BusinessException.class,
                () -> auth.setEnabled("tenantadmin", false, "admin"));
        assertThrows(BusinessException.class,
                () -> auth.resetPassword("tenantadmin", "BmTenant456", "admin"));
        // 已有租戶管理員時本機 bootstrap 拒絕再建
        assertTrue(auth.hasTenantAdmin());
        assertThrows(BusinessException.class,
                () -> auth.createFirstTenantAdmin("bm_ta3", "BmTa3123", null));
    }

    @Test
    @DisplayName("BM02: 舊 ADMIN 帳號庫遷移為 ACCOUNTING_ADMIN（資料保留、冪等）＋首位租戶管理員 bootstrap")
    void bm02_legacyAdminMigration() throws Exception {
        Path authDb = Paths.get(DbManager.USER_AUTH_DB_PATH);
        Path backup = Paths.get(DbManager.USER_AUTH_DB_PATH + ".bm-backup");
        Files.deleteIfExists(backup);
        boolean existed = Files.exists(authDb);
        if (existed) Files.move(authDb, backup);
        try {
            // BL tip 形狀的舊帳號庫：CHECK 含 'ADMIN'
            try (Connection conn = DriverManager.getConnection(
                    "jdbc:sqlite:" + DbManager.USER_AUTH_DB_PATH);
                 Statement st = conn.createStatement()) {
                st.execute("CREATE TABLE users (username TEXT PRIMARY KEY, "
                        + "password TEXT NOT NULL, display_name TEXT NOT NULL, "
                        + "role TEXT NOT NULL CHECK (role IN "
                        + "('ADMIN','MAKER','CHECKER','AUDITOR')), "
                        + "enabled INTEGER NOT NULL DEFAULT 1, "
                        + "must_change_password INTEGER NOT NULL DEFAULT 0, "
                        + "failed_attempts INTEGER NOT NULL DEFAULT 0, "
                        + "last_failed_at INTEGER NOT NULL DEFAULT 0, "
                        + "locked_until INTEGER NOT NULL DEFAULT 0)");
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO users VALUES (?,?,?,?,1,0,0,0,0)")) {
                    ps.setString(1, "admin");
                    ps.setString(2, AuthService.hashPassword("admin123"));
                    ps.setString(3, "Admin (系統管理員)");
                    ps.setString(4, "ADMIN");
                    ps.executeUpdate();
                    ps.setString(1, "amy");
                    ps.setString(2, AuthService.hashPassword("amy123"));
                    ps.setString(3, "Amy");
                    ps.setString(4, "MAKER");
                    ps.executeUpdate();
                }
            }
            AuthService auth = new AuthService();
            assertEquals(OperatorRole.ACCOUNTING_ADMIN, auth.getAccount("Admin").role(),
                    "舊 ADMIN 應遷移為 ACCOUNTING_ADMIN");
            assertEquals(OperatorRole.MAKER, auth.getAccount("Amy").role());
            assertFalse(auth.hasTenantAdmin());
            SessionContext.clear();
            auth.login("admin", "admin123"); // 密碼保留可登入
            SessionContext.clear();
            // 冪等：再次 init 不改資料
            AuthService again = new AuthService();
            assertEquals(OperatorRole.ACCOUNTING_ADMIN, again.getAccount("Admin").role());
            // 首位租戶管理員本機 bootstrap（僅一次）
            again.createFirstTenantAdmin("bmtenant", "BmTenant123", null);
            assertEquals(OperatorRole.TENANT_ADMIN, again.getAccount("bmtenant").role());
            assertTrue(again.mustChangePassword("bmtenant"), "首次登入強制改密碼");
            assertThrows(BusinessException.class,
                    () -> again.createFirstTenantAdmin("bmtenant2", "BmTenant456", null));
        } finally {
            SessionContext.clear();
            Files.deleteIfExists(authDb);
            Files.deleteIfExists(Paths.get(authDb + "-wal"));
            Files.deleteIfExists(Paths.get(authDb + "-shm"));
            if (existed) Files.move(backup, authDb);
            new AuthService(); // 還原白名單
            SessionContext.clear();
        }
    }

    @Test
    @DisplayName("BM03: schema v17→v18 遷移（上限鏡像表、資料保留、冪等）")
    void bm03_schemaV18Migration() throws Exception {
        assertEquals(18, DbManager.CURRENT_SCHEMA_VERSION);
        try (Connection conn = DbManager.get()) {
            assertEquals(18, DbManager.getSchemaVersion(conn));
            // 模擬 v17 帳套：移除 v18 表、版本降回 17，放入一筆科目資料標記
            try (Statement st = conn.createStatement()) {
                st.execute("DROP TABLE IF EXISTS tenant_workstation_limits");
                st.execute("UPDATE system_meta SET meta_value='17' "
                        + "WHERE meta_key='schema_version'");
            }
            long accountsBefore;
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM accounts")) {
                assertTrue(rs.next());
                accountsBefore = rs.getLong(1);
            }
            DbManager.migrateSchema(conn, TEST_DB_PATH);
            assertEquals(18, DbManager.getSchemaVersion(conn));
            try (Statement st = conn.createStatement()) {
                st.execute("INSERT INTO tenant_workstation_limits"
                        + "(tenant_id, max_workstations, source) "
                        + "VALUES ('bm-tenant', 3, 'test')");
                try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM accounts")) {
                    assertTrue(rs.next());
                    assertEquals(accountsBefore, rs.getLong(1), "遷移保留既有資料");
                }
            }
            // 冪等：現行版本再開庫守衛不改資料
            DbManager.migrateSchema(conn, TEST_DB_PATH);
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery(
                         "SELECT max_workstations FROM tenant_workstation_limits "
                                 + "WHERE tenant_id='bm-tenant'")) {
                assertTrue(rs.next());
                assertEquals(3, rs.getInt(1));
            }
        }
    }

    @Test
    @DisplayName("BM04: 系統管理員設定上限→心跳下發→客戶伺服器快取／鏡像／審計；負值拒絕")
    void bm04_limitDistribution() throws Exception {
        startSystemServer();
        try (WorkstationClient sysAdmin = connectSystem()) {
            Payload login = sysAdmin.login("sysadmin", "SysAdmin123");
            assertEquals("SYSTEM_ADMIN", login.getString(Protocol.F_ROLE));
            sysAdmin.request(Protocol.MSG_TENANT_SET_STATUS, Payload.create()
                    .putString(SystemServer.F_TENANT_ID, "bm-tenant")
                    .putString(SystemServer.F_TENANT_STATUS, "ACTIVE")
                    .putString(SystemServer.F_NODE_TOKEN, "node-token-bm")
                    .putLong(SystemServer.F_WORKSTATION_LIMIT, 2));
            Payload list = sysAdmin.request(Protocol.MSG_TENANT_LIST, Payload.create());
            assertTrue(list.getStrings(SystemServer.F_TENANT_LINE).stream()
                    .anyMatch(l -> l.startsWith("bm-tenant|ACTIVE|") && l.endsWith("|2")),
                    list.getStrings(SystemServer.F_TENANT_LINE).toString());
            // 負值拒絕
            var ex = assertThrows(WorkstationClient.RemoteException.class, () ->
                    sysAdmin.request(Protocol.MSG_TENANT_SET_STATUS, Payload.create()
                            .putString(SystemServer.F_TENANT_ID, "bm-tenant")
                            .putString(SystemServer.F_TENANT_STATUS, "ACTIVE")
                            .putLong(SystemServer.F_WORKSTATION_LIMIT, -1)));
            assertEquals(Protocol.ERR_BUSINESS, ex.errorCode);
        }
        // 系統伺服器審計：上限變更一筆
        try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + SYS_DB);
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT detail, operator FROM sys_audit "
                             + "WHERE action='WORKSTATION_LIMIT_SET' AND tenant_id='bm-tenant'");
             ResultSet rs = ps.executeQuery()) {
            assertTrue(rs.next(), "應有 WORKSTATION_LIMIT_SET 審計");
            assertEquals("limit 0 -> 2", rs.getString(1));
            assertEquals("sysadmin", rs.getString(2));
        }
        // 客戶伺服器經心跳取得上限並快取
        server.configureSystemLink(new CustomerServer.SystemLinkConfig(
                "::1", systemPort, "bm-tenant", "node-token-bm", "1.0.0",
                fp -> fp.equals(fingerprint), GRACE_FILE));
        CustomerServer.SystemLinkStatus status = server.refreshSystemLinkStatus();
        assertEquals("ACTIVE", status.tenantStatus());
        assertEquals(2, status.workstationLimit());
        assertEquals(2, server.workstationLimit());
        assertEquals(2, TenantSecurityService.workstationLimitCache("bm-tenant"));
        // 帳套鏡像（schema v18）
        try (Connection conn = DbManager.get();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT max_workstations FROM tenant_workstation_limits "
                             + "WHERE tenant_id='bm-tenant'");
             ResultSet rs = ps.executeQuery()) {
            assertTrue(rs.next(), "應有上限鏡像列");
            assertEquals(2, rs.getInt(1));
        }
        // 後台唯讀呈現：租戶管理員可查系統連結上限與目前連線數
        try (WorkstationClient tenantAdmin = connect()) {
            tenantAdmin.login("tenantadmin", "tenant123");
            Payload link = tenantAdmin.request(
                    Protocol.MSG_SYSTEM_LINK_STATUS, Payload.create());
            assertEquals(2, link.getLongOr(Operations.F_WORKSTATION_LIMIT, -1));
            assertEquals(1, link.getLongOr(Operations.F_SESSION_COUNT, -1));
        }
    }

    @Test
    @DisplayName("BM05: 上限執行 — 達上限拒新登入不踢既有、調降僅擋新、0 不限、登出後可再登入、拒絕寫審計")
    void bm05_limitEnforcement() throws Exception {
        Files.writeString(GRACE_FILE, Instant.now().toString());
        server.configureSystemLink(new CustomerServer.SystemLinkConfig(
                "::1", 1, "bm-tenant", "node-token-bm", "1.0.0",
                fp -> fp.equals(fingerprint), GRACE_FILE));
        server.applyWorkstationLimit(2, "bm-tenant", "test");
        try (WorkstationClient maker = connect();
             WorkstationClient checker = connect()) {
            maker.login("bm_maker", "BmMaker123");
            checker.login("bm_checker", "BmChecker123");
            // 達上限：第三台拒絕，錯誤碼與訊息明確
            try (WorkstationClient third = connect()) {
                var ex = assertThrows(WorkstationClient.RemoteException.class,
                        () -> third.login("bm_auditor", "BmAuditor123"));
                assertEquals(Protocol.ERR_WORKSTATION_LIMIT_EXCEEDED, ex.errorCode);
                assertTrue(ex.getMessage().contains("上限 2"), ex.getMessage());
            }
            // 既有連線不受影響
            assertNotNull(maker.request(Protocol.MSG_WHOAMI, Payload.create())
                    .getString(Protocol.F_USERNAME));
            // 調降至低於目前連線數：不踢既有、仍擋新登入
            server.applyWorkstationLimit(1, "bm-tenant", "test");
            assertNotNull(checker.request(Protocol.MSG_WHOAMI, Payload.create())
                    .getString(Protocol.F_USERNAME));
            try (WorkstationClient third = connect()) {
                assertThrows(WorkstationClient.RemoteException.class,
                        () -> third.login("bm_auditor", "BmAuditor123"));
            }
            // 強制登出一台後（回到上限內）新登入允許
            server.applyWorkstationLimit(2, "bm-tenant", "test");
            assertEquals(1, server.forceLogout("Bm_maker"));
            try (WorkstationClient third = connect()) {
                third.login("bm_auditor", "BmAuditor123");
                // 0＝不限
                server.applyWorkstationLimit(0, "bm-tenant", "test");
                try (WorkstationClient fourth = connect()) {
                    fourth.login("bm_maker", "BmMaker123");
                }
            }
        }
        // 超限拒絕審計已寫入 tenant_auth_audit
        try (Connection conn = DbManager.openAuxiliaryLease(
                TenantSecurityService.AUTH_DB_PATH, DbManager.LeaseKind.TENANT_AUTH);
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT COUNT(*) FROM tenant_auth_audit "
                             + "WHERE action='WORKSTATION_LIMIT_REJECTED'");
             ResultSet rs = ps.executeQuery()) {
            assertTrue(rs.next());
            assertTrue(rs.getInt(1) >= 2, "兩次超限拒絕皆應寫審計，實際 " + rs.getInt(1));
        }
    }

    @Test
    @DisplayName("BM06: socket 層角色分離 — 會計管理員／租戶管理員各行其職")
    void bm06_socketRoleSeparation() throws Exception {
        try (WorkstationClient accounting = connect();
             WorkstationClient tenantAdmin = connect()) {
            accounting.login("admin", "admin123");
            tenantAdmin.login("tenantadmin", "tenant123");
            // 會計管理員：人員清單可、租戶清單／強制登出拒
            assertFalse(accounting.request(Protocol.MSG_USER_LIST, Payload.create())
                    .getStrings(Operations.F_LINE).isEmpty());
            var ex1 = assertThrows(WorkstationClient.RemoteException.class, () ->
                    accounting.request(Protocol.MSG_TENANT_LIST_LOCAL, Payload.create()));
            assertEquals(Protocol.ERR_BUSINESS, ex1.errorCode);
            var ex2 = assertThrows(WorkstationClient.RemoteException.class, () ->
                    accounting.request(Protocol.MSG_FORCE_LOGOUT, Payload.create()
                            .putString(CustomerServer.F_TARGET_USERNAME, "bm_maker")));
            assertEquals(Protocol.ERR_FORBIDDEN, ex2.errorCode);
            // 租戶管理員：租戶清單／工作站清單可、人員清單／建帳號拒
            assertNotNull(tenantAdmin.request(
                    Protocol.MSG_TENANT_LIST_LOCAL, Payload.create()));
            assertFalse(tenantAdmin.request(
                    Protocol.MSG_WORKSTATION_LIST, Payload.create())
                    .getStrings(CustomerServer.F_WORKSTATION).isEmpty());
            var ex3 = assertThrows(WorkstationClient.RemoteException.class, () ->
                    tenantAdmin.request(Protocol.MSG_USER_LIST, Payload.create()));
            assertEquals(Protocol.ERR_FORBIDDEN, ex3.errorCode);
            assertThrows(WorkstationClient.RemoteException.class, () ->
                    tenantAdmin.request(Protocol.MSG_USER_CREATE, Payload.create()
                            .putString(Protocol.F_USERNAME, "bm_sock_new")
                            .putString(CustomerServer.F_PASSWORD, "BmSock123")
                            .putString(Protocol.F_ROLE, "MAKER")));
        }
    }

    @Test
    @DisplayName("BM07: UI／文件接線靜態檢查（分屏、上限欄位、示範帳號、手冊）")
    void bm07_wiring() throws Exception {
        Path root = repoRoot();
        String adminFxml = Files.readString(
                root.resolve("src/main/resources/fxml/admin.fxml"));
        assertTrue(adminFxml.contains("fx:id=\"personnelSection\""));
        assertTrue(adminFxml.contains("fx:id=\"tenantSection\""));
        assertTrue(adminFxml.contains("fx:id=\"workstationLimitLabel\""));
        String loginFxml = Files.readString(
                root.resolve("src/main/resources/fxml/login.fxml"));
        assertTrue(loginFxml.contains("tenantadmin"));
        assertTrue(loginFxml.contains("租戶管理員"));
        String systemAdmin = Files.readString(root.resolve(
                "src/main/java/com/ledger/net/SystemAdminApp.java"));
        assertTrue(systemAdmin.contains("F_WORKSTATION_LIMIT"));
        assertTrue(systemAdmin.contains("設定工作站上限"));
        String customerAdmin = Files.readString(root.resolve(
                "src/main/java/com/ledger/net/CustomerAdminApp.java"));
        assertTrue(customerAdmin.contains("ACCOUNTING_ADMIN"));
        assertTrue(customerAdmin.contains("TENANT_ADMIN"));
        assertFalse(customerAdmin.contains("\"ADMIN\""), "角色選單不得再含舊 ADMIN");
        String manual = Files.readString(root.resolve("docs/user-manual.md"));
        assertTrue(manual.contains("租戶管理員"));
        assertTrue(manual.contains("工作站上限"));
        assertTrue(manual.contains("會計管理員"));
    }

    private static Path repoRoot() {
        for (Path candidate : List.of(Path.of(""), Path.of("../../java-final"))) {
            if (Files.exists(candidate.resolve("src/main/resources/fxml/admin.fxml"))) {
                return candidate;
            }
        }
        return Path.of("");
    }
}
