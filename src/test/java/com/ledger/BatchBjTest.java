package com.ledger;

import com.ledger.config.DbManager;
import com.ledger.config.SessionContext;
import com.ledger.config.TenantSecurityService;
import com.ledger.dao.AccountDao;
import com.ledger.dao.AuditDao;
import com.ledger.dao.FiscalPeriodDao;
import com.ledger.dao.VoucherDao;
import com.ledger.exception.BusinessException;
import com.ledger.model.Voucher;
import com.ledger.service.AdjustmentService;
import com.ledger.service.FixedAssetService;
import com.ledger.service.VoucherService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * BJ 批：用量法批次輸入（整批同一交易）、alpha／beta 殘留 ADMIN 一鍵
 * 清理＋audit、視覺 harness 擴充接線（靜態檢查，截圖由 windows-visual
 * runner 產出）。
 */
public class BatchBjTest {

    private static final String TEST_DB_PATH = "data/test_batch_bj.db";
    private static final String POST_EXCEPTION_REASON = "測試例外：歷史日期傳票（BJ 批測試資料）";

    private VoucherService voucherService;
    private FixedAssetService fixedAssetService;

    @BeforeEach
    void setUp() throws Exception {
        DbManager.closeCurrent();
        for (String suffix : new String[]{"", "-wal", "-shm"}) {
            Files.deleteIfExists(Paths.get(TEST_DB_PATH + suffix));
        }
        SessionContext.clear();
        System.setProperty("ledger.test", "true");
        SessionContext.enableTestIdentityProvider("Amy");
        DbManager.switchDatabase(TEST_DB_PATH);
        AccountDao accountDao = new AccountDao();
        voucherService = new VoucherService(new VoucherDao(), new FiscalPeriodDao(),
                new AuditDao(), accountDao);
        AdjustmentService adjustmentService = new AdjustmentService(voucherService, accountDao);
        fixedAssetService = new FixedAssetService(voucherService, accountDao, adjustmentService);
    }

    @AfterEach
    void tearDown() {
        SessionContext.clear();
        DbManager.closeCurrent();
    }

    private void acquireUsage(String code) {
        Voucher draft = fixedAssetService.acquireAsset(code, "測試資產 " + code,
                "1401", 100_000L, 0L, 60, "1511", "5208", "2026-01-01", "1101", "Amy",
                "UNITS_OF_PRODUCTION", 10_000L);
        voucherService.post(draft.id(), "Bob", POST_EXCEPTION_REASON);
    }

    @Test
    @DisplayName("BJ01 批次用量多資產多月份一次登錄成功")
    void bj01BatchUsageSuccess() {
        acquireUsage("FA-BJ1");
        acquireUsage("FA-BJ2");
        int count = fixedAssetService.recordUsageBatch(List.of(
                new FixedAssetService.UsageBatchEntry("FA-BJ1", "2026-02", new BigDecimal("100")),
                new FixedAssetService.UsageBatchEntry("FA-BJ1", "2026-03", new BigDecimal("120")),
                new FixedAssetService.UsageBatchEntry("FA-BJ2", "2026-02", new BigDecimal("40"))),
                "Amy");
        assertEquals(3, count);
        assertEquals(2, fixedAssetService.listUsageHistory("FA-BJ1").size());
        assertEquals(1, fixedAssetService.listUsageHistory("FA-BJ2").size());
    }

    @Test
    @DisplayName("BJ02 批次任一列不合法整批拒絕不寫入")
    void bj02BatchUsageAtomicReject() {
        acquireUsage("FA-BJ3");
        assertThrows(BusinessException.class, () -> fixedAssetService.recordUsageBatch(List.of(
                new FixedAssetService.UsageBatchEntry("FA-BJ3", "2026-02", new BigDecimal("100")),
                new FixedAssetService.UsageBatchEntry("FA-NONE", "2026-02", new BigDecimal("10"))),
                "Amy"));
        assertTrue(fixedAssetService.listUsageHistory("FA-BJ3").isEmpty(),
                "整批拒絕時第一列亦不得寫入");
    }

    @Test
    @DisplayName("BJ03 批次同資產同月份重複列拒絕")
    void bj03BatchUsageDuplicateReject() {
        acquireUsage("FA-BJ4");
        assertThrows(BusinessException.class, () -> fixedAssetService.recordUsageBatch(List.of(
                new FixedAssetService.UsageBatchEntry("FA-BJ4", "2026-02", new BigDecimal("100")),
                new FixedAssetService.UsageBatchEntry("FA-BJ4", "2026-02", new BigDecimal("50"))),
                "Amy"));
        assertTrue(fixedAssetService.listUsageHistory("FA-BJ4").isEmpty());
    }

    @Test
    @DisplayName("BJ04 alpha/beta 清理僅租戶管理員（BM）、停用授權寫 audit 且冪等")
    void bj04CleanupLegacyTenants() throws Exception {
        DbManager.clearCurrentTenant();
        DbManager.closeAllTenants();
        TenantSecurityService.resetForTest();
        Path auth = Paths.get(TenantSecurityService.AUTH_DB_PATH);
        for (String suffix : new String[]{"", "-wal", "-shm"}) {
            Files.deleteIfExists(Paths.get(auth + suffix));
        }
        TenantSecurityService.initDb();
        SessionContext.enableTestIdentityProvider("TenantAdmin");
        TenantSecurityService.grant("tenant_alpha", "legacy seed", "TenantAdmin");
        TenantSecurityService.grant("tenant_beta", "legacy seed", "TenantAdmin");
        TenantSecurityService.grantUser("amy", "tenant_alpha", "TenantAdmin");
        TenantSecurityService.grantUser("bob", "tenant_beta", "TenantAdmin");

        // 非 ADMIN 拒絕（Amy 為 MAKER 種子身分）
        SessionContext.enableTestIdentityProvider("Amy");
        assertThrows(Exception.class,
                () -> TenantSecurityService.cleanupLegacyTestTenants("Amy"));
        assertTrue(TenantSecurityService.isAuthorized("tenant_alpha"));

        SessionContext.enableTestIdentityProvider("TenantAdmin");
        TenantSecurityService.LegacyTenantCleanupResult r =
                TenantSecurityService.cleanupLegacyTestTenants("TenantAdmin");
        assertEquals(2, r.tenantsDisabled());
        assertEquals(2, r.userGrantsDisabled());
        assertFalse(TenantSecurityService.isAuthorized("tenant_alpha"));
        assertFalse(TenantSecurityService.isAuthorized("tenant_beta"));
        assertTrue(TenantSecurityService.isAuthorized("demo"), "其他租戶不受影響");

        // audit 已寫入
        try (Connection conn = DbManager.openAuxiliaryLease(
                TenantSecurityService.AUTH_DB_PATH, DbManager.LeaseKind.TENANT_AUTH);
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT COUNT(*) FROM tenant_auth_audit"
                             + " WHERE action = 'CLEANUP_LEGACY_TEST_TENANTS' AND operator = 'TenantAdmin'");
             ResultSet rs = ps.executeQuery()) {
            assertTrue(rs.next());
            assertEquals(1, rs.getInt(1));
        }

        // 冪等：第二次回傳 0/0
        TenantSecurityService.LegacyTenantCleanupResult again =
                TenantSecurityService.cleanupLegacyTestTenants("TenantAdmin");
        assertEquals(0, again.tenantsDisabled());
        assertEquals(0, again.userGrantsDisabled());
    }

    private static Path repoRoot() {
        for (Path candidate : List.of(Path.of(""), Path.of("../../java-final"))) {
            if (Files.exists(candidate.resolve("src/main/resources/fxml/system-tab.fxml"))) {
                return candidate;
            }
        }
        return Path.of("");
    }

    @Test
    @DisplayName("BJ05 UI 與 harness 接線靜態檢查")
    void bj05Wiring() throws Exception {
        String systemFxml = Files.readString(
                repoRoot().resolve("src/main/resources/fxml/system-tab.fxml"), StandardCharsets.UTF_8);
        assertTrue(systemFxml.contains("batchUsageInputArea"));
        assertTrue(systemFxml.contains("#onBatchRecordUsage"));
        String adminFxml = Files.readString(
                repoRoot().resolve("src/main/resources/fxml/admin.fxml"), StandardCharsets.UTF_8);
        assertTrue(adminFxml.contains("#onCleanupLegacyTenants"));
        String harness = Files.readString(
                repoRoot().resolve("tools/windows-visual/WindowsVisualHarness.java"), StandardCharsets.UTF_8);
        assertTrue(harness.contains("10-note-editor"));
        assertTrue(harness.contains("11-signature-preview"));
        assertTrue(harness.contains("native dialog not opened"),
                "FileChooser 原生對話框未驗須明示");
    }
}
