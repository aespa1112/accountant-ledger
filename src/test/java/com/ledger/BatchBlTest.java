package com.ledger;

import com.ledger.config.SessionContext;
import com.ledger.controller.WindowSizing;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Batch BL：登入畫面示範帳號清單僅 DEMO／TEST 顯示。
 * 正式模式只種入 admin（隨機臨時密碼），畫面若照列 amy/bob 等示範帳號
 * 會誤導使用者登入不存在的帳號（2026-12-30 Win11 實機）。
 */
public class BatchBlTest {

    /** repo 根目錄：CI 工作目錄即 repo；本地手動 runner 工作目錄為 build-libs/run。 */
    private static Path repoRoot() {
        for (Path candidate : List.of(Path.of(""), Path.of("../../java-final"))) {
            if (Files.exists(candidate.resolve("run-workstation.bat"))) {
                return candidate;
            }
        }
        return Path.of("");
    }

    @Test
    @DisplayName("BL01: 示範帳號清單僅 LEDGER_ENV=DEMO/TEST 顯示，正式/未設定/其他值隱藏")
    void bl01DemoAccountsVisibilityPredicate() {
        assertTrue(SessionContext.shouldShowDemoAccounts("DEMO"));
        assertTrue(SessionContext.shouldShowDemoAccounts("demo"));
        assertTrue(SessionContext.shouldShowDemoAccounts("TEST"));
        assertTrue(SessionContext.shouldShowDemoAccounts("test"));
        assertFalse(SessionContext.shouldShowDemoAccounts("PRODUCTION"));
        assertFalse(SessionContext.shouldShowDemoAccounts("production"));
        assertFalse(SessionContext.shouldShowDemoAccounts(null));
        assertFalse(SessionContext.shouldShowDemoAccounts(""));
        assertFalse(SessionContext.shouldShowDemoAccounts("FOO"));
    }

    @Test
    @DisplayName("BL02: login.fxml 示範帳號容器有 fx:id，LoginController initialize 套用顯示判斷")
    void bl02LoginFxmlWiring() throws IOException {
        String fxml = Files.readString(
                repoRoot().resolve("src/main/resources/fxml/login.fxml"));
        assertTrue(fxml.contains("fx:id=\"demoAccountsBox\""),
                "login.fxml 示範帳號容器應有 fx:id=\"demoAccountsBox\"");
        assertTrue(fxml.contains("fx:id=\"demoAccountsSpacer\""),
                "login.fxml 示範帳號間隔應有 fx:id=\"demoAccountsSpacer\"");

        String controller = Files.readString(repoRoot().resolve(
                "src/main/java/com/ledger/controller/LoginController.java"));
        assertTrue(controller.contains("demoAccountsBox"),
                "LoginController 應綁定 demoAccountsBox");
        assertTrue(controller.contains("SessionContext.shouldShowDemoAccounts()"),
                "LoginController 應以 SessionContext.shouldShowDemoAccounts() 判斷顯示");
        assertTrue(controller.contains("demoAccountsBox.setVisible("),
                "LoginController 應設定 demoAccountsBox 可見性");
        assertTrue(controller.contains("demoAccountsBox.setManaged("),
                "LoginController 應設定 demoAccountsBox managed 以收起版面空間");
    }

    @Test
    @DisplayName("BL03: admin 新增人員密碼提示與實際規則一致（至少 8 字元含字母數字）")
    void bl03AdminPasswordPrompt() throws IOException {
        String fxml = Files.readString(
                repoRoot().resolve("src/main/resources/fxml/admin.fxml"));
        assertTrue(fxml.contains("promptText=\"至少 8 字元，含字母與數字\""),
                "admin.fxml newPassword 提示應為「至少 8 字元，含字母與數字」");
        assertFalse(fxml.contains("至少 4 字元"),
                "admin.fxml 不得殘留錯誤的「至少 4 字元」提示");
    }

    @Test
    @DisplayName("BL04: 狀態訊息標籤在新增人員按鈕旁，AdminController 雙標籤同步寫入")
    void bl04AdminStatusLabelPlacement() throws IOException {
        String fxml = Files.readString(
                repoRoot().resolve("src/main/resources/fxml/admin.fxml"));
        int createBtn = fxml.indexOf("onAction=\"#onCreateUser\"");
        int userMsg = fxml.indexOf("fx:id=\"userMsgLabel\"");
        int tenantSection = fxml.indexOf("租戶授權管理");
        assertTrue(createBtn >= 0 && userMsg > createBtn,
                "userMsgLabel 應位於新增人員按鈕之後（同列相鄰）");
        assertTrue(tenantSection > userMsg,
                "userMsgLabel 應位於租戶區之前，不必捲動即可見");
        assertTrue(fxml.contains("fx:id=\"msgLabel\""),
                "底部 msgLabel 應保留供租戶區就近顯示");

        String controller = Files.readString(repoRoot().resolve(
                "src/main/java/com/ledger/controller/AdminController.java"));
        assertTrue(controller.contains("userMsgLabel.setText("),
                "AdminController 應寫入 userMsgLabel");
        assertTrue(controller.contains("msgLabel.setText("),
                "AdminController 應同步寫入底部 msgLabel");
    }

    @Test
    @DisplayName("BL05: 視窗尺寸以可視範圍 95% 為上限，大螢幕維持偏好尺寸")
    void bl05WindowSizingFit() {
        double[] large = WindowSizing.fit(1180, 800, 1920, 1040);
        assertEquals(1180, large[0], 0.001);
        assertEquals(800, large[1], 0.001);

        double[] scaled = WindowSizing.fit(1180, 800, 1024, 700);
        assertEquals(1024 * 0.95, scaled[0], 0.001);
        assertEquals(700 * 0.95, scaled[1], 0.001);

        double[] admin = WindowSizing.fit(760, 780, 800, 700);
        assertEquals(760, admin[0], 0.001);
        assertEquals(700 * 0.95, admin[1], 0.001);
    }

    @Test
    @DisplayName("BL06: 期間分頁長說明標籤 wrapText 且 maxWidth 不超過 320")
    void bl06PeriodNoteLabelsWrap() throws IOException {
        String fxml = Files.readString(
                repoRoot().resolve("src/main/resources/fxml/period-tab.fxml"));
        Matcher m = Pattern.compile("wrapText=\"true\" maxWidth=\"(\\d+)\"").matcher(fxml);
        int count = 0;
        while (m.find()) {
            count++;
            assertTrue(Integer.parseInt(m.group(1)) <= 320,
                    "期間說明標籤 maxWidth 應 <= 320，窄視窗才不溢出裁切");
        }
        assertEquals(3, count, "期間分頁應有 3 個 wrapText 說明標籤");
    }
}
