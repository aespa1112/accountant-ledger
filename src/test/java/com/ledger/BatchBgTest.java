package com.ledger;

import com.ledger.config.DbManager;
import com.ledger.config.SessionContext;
import com.ledger.dao.AccountDao;
import com.ledger.dao.AuditDao;
import com.ledger.dao.FiscalPeriodDao;
import com.ledger.dao.VoucherDao;
import com.ledger.exception.BusinessException;
import com.ledger.service.BackupService;
import com.ledger.service.VoucherService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Batch BG：既有帳套預設補啟用（不升 schema）。
 *
 * <p>開庫時僅補缺失的 AG 預設鍵（鍵不存在才補）；已設定值不覆寫，
 * 含 CHECKER 明確關閉。冪等且寫 DEFAULTS_BACKFILL audit；
 * CHECKER 改設定權限與職責分離不變。</p>
 */
public class BatchBgTest {

    private static final String TEST_DB_PATH = "data/test_batch_bg.db";

    private VoucherService voucherService;
    private BackupService backupService;

    @BeforeEach
    void setUp() throws SQLException, IOException {
        DbManager.closeCurrent();
        for (String suffix : List.of("", "-wal", "-shm")) {
            Files.deleteIfExists(Paths.get(TEST_DB_PATH + suffix));
        }
        SessionContext.clear();
        System.setProperty("ledger.test", "true");
        SessionContext.enableTestIdentityProvider("Amy");
        DbManager.switchDatabase(TEST_DB_PATH);
        voucherService = new VoucherService(new VoucherDao(), new FiscalPeriodDao(),
                new AuditDao(), new AccountDao());
        backupService = new BackupService();
    }

    @AfterEach
    void tearDown() {
        SessionContext.clear();
        DbManager.closeCurrent();
    }

    private void reopen() throws SQLException {
        DbManager.closeCurrent();
        DbManager.switchDatabase(TEST_DB_PATH);
    }

    private String meta(String key) throws SQLException {
        try (Connection conn = DbManager.get();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT meta_value FROM system_meta WHERE meta_key = ?")) {
            ps.setString(1, key);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    private void exec(String sql) throws SQLException {
        try (Connection conn = DbManager.get(); Statement st = conn.createStatement()) {
            st.executeUpdate(sql);
        }
    }

    private long backfillAuditCount() throws SQLException {
        try (Connection conn = DbManager.get(); Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT count(*) FROM audit_log WHERE action = 'DEFAULTS_BACKFILL'")) {
            return rs.next() ? rs.getLong(1) : 0;
        }
    }

    @Test
    @DisplayName("BG01: 部分缺鍵僅補缺失，已設定值（含自訂）不覆寫")
    void testBG01_PartialMissingOnly() throws Exception {
        exec("DELETE FROM system_meta WHERE meta_key IN "
                + "('attachment_rule_types','backup_retention_count')");
        exec("UPDATE system_meta SET meta_value = 'ENFORCE' "
                + "WHERE meta_key = 'attachment_rule_mode'");
        exec("UPDATE system_meta SET meta_value = '48' "
                + "WHERE meta_key = 'backup_schedule_interval_hours'");
        reopen();
        assertEquals("收款傳票,付款傳票", meta("attachment_rule_types"));
        assertEquals("14", meta("backup_retention_count"));
        assertEquals("ENFORCE", meta("attachment_rule_mode"), "已設定不覆寫");
        assertEquals("48", meta("backup_schedule_interval_hours"), "已設定不覆寫");
        assertEquals(1, backfillAuditCount());
    }

    @Test
    @DisplayName("BG02: 明確關閉（排程 false／附件種類清空）重開不被補啟用")
    void testBG02_ExplicitOffPreserved() throws Exception {
        voucherService.setAttachmentRule("WARN", List.of(), 0, "Bob");
        backupService.updateScheduleSettings(false, "INTERVAL", 24, "02:00", 14, "Bob");
        reopen();
        assertFalse(backupService.getScheduleSettings().enabled());
        assertTrue(voucherService.getAttachmentRule().types().isEmpty());
        assertEquals(0, backfillAuditCount(), "無缺鍵不寫 audit");
    }

    @Test
    @DisplayName("BG03: 補啟用冪等——第二次重開不重複補、不重複 audit")
    void testBG03_Idempotent() throws Exception {
        exec("DELETE FROM system_meta WHERE meta_key = 'backup_schedule_enabled'");
        reopen();
        assertEquals("true", meta("backup_schedule_enabled"));
        assertEquals(1, backfillAuditCount());
        reopen();
        assertEquals("true", meta("backup_schedule_enabled"));
        assertEquals(1, backfillAuditCount(), "冪等：不重複 audit");
    }

    @Test
    @DisplayName("BG04: 補啟用後權限不變——MAKER 不可改設定、CHECKER 可關閉且維持")
    void testBG04_PermissionsUnchanged() throws Exception {
        exec("DELETE FROM system_meta WHERE meta_key LIKE 'backup_%' "
                + "OR meta_key LIKE 'attachment_rule_%'");
        reopen();
        assertTrue(backupService.getScheduleSettings().enabled());
        assertThrows(BusinessException.class,
                () -> voucherService.setAttachmentRule("ENFORCE", List.of("收款傳票"), 0, "Amy"));
        assertThrows(Exception.class,
                () -> backupService.updateScheduleSettings(false, "INTERVAL", 24, "02:00", 14, "Amy"));
        backupService.updateScheduleSettings(false, "INTERVAL", 24, "02:00", 14, "Bob");
        reopen();
        assertFalse(backupService.getScheduleSettings().enabled(), "CHECKER 關閉後不被補回");
    }
}
