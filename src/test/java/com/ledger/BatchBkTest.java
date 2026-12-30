package com.ledger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Batch BK：Windows 啟動腳本 ASCII＋CRLF 把關。
 * cmd.exe 會誤解析 UTF-8 中文／LF-only 的 .bat（2026-12-30 實機：
 * GitHub ZIP 的 run.bat 把 'equ'、'f' 等殘段當命令執行，未達 Maven）。
 */
public class BatchBkTest {

    /** repo 根目錄：CI 工作目錄即 repo；本地手動 runner 工作目錄為 build-libs/run。 */
    private static Path repoRoot() {
        for (Path candidate : List.of(Path.of(""), Path.of("../../java-final"))) {
            if (Files.exists(candidate.resolve("run-workstation.bat"))) {
                return candidate;
            }
        }
        return Path.of("");
    }

    private static final List<String> BATS = List.of(
            "run.bat", "run-system-server.bat", "run-system-admin.bat",
            "run-customer-server.bat", "run-customer-admin.bat", "run-workstation.bat");

    @Test
    @DisplayName("BK01: 六支 .bat 皆純 ASCII 且 CRLF 換行（無 bare LF）")
    void bk01BatsAsciiCrlf() throws IOException {
        for (String name : BATS) {
            byte[] bytes = Files.readAllBytes(repoRoot().resolve(name));
            assertTrue(bytes.length > 0, name + " 不得為空");
            boolean sawCrlf = false;
            for (int i = 0; i < bytes.length; i++) {
                int b = bytes[i] & 0xFF;
                assertTrue(b < 128, name + " 含非 ASCII 位元組於 offset " + i);
                if (b == '\n') {
                    assertTrue(i > 0 && bytes[i - 1] == '\r',
                            name + " 含 bare LF 於 offset " + i);
                    sawCrlf = true;
                }
                if (b == '\r') {
                    assertTrue(i + 1 < bytes.length && bytes[i + 1] == '\n',
                            name + " 含 lone CR 於 offset " + i);
                }
            }
            assertTrue(sawCrlf, name + " 應使用 CRLF 換行");
        }
    }

    @Test
    @DisplayName("BK02: .gitattributes 鎖定 bat CRLF、sh LF")
    void bk02GitattributesEol() throws IOException {
        String attrs = Files.readString(repoRoot().resolve(".gitattributes"));
        assertTrue(attrs.contains("*.bat text eol=crlf"), ".gitattributes 缺 bat CRLF 規則");
        assertTrue(attrs.contains("*.sh text eol=lf"), ".gitattributes 缺 sh LF 規則");
    }

    @Test
    @DisplayName("BK03: run.bat Maven fallback 用 %USERPROFILE% 且 call 呼叫、失敗 pause")
    void bk03RunBatFallback() throws IOException {
        String run = Files.readString(repoRoot().resolve("run.bat"));
        assertTrue(run.contains("%USERPROFILE%\\tools\\apache-maven-3.9.9\\bin\\mvn.cmd"),
                "run.bat fallback 應以 %USERPROFILE% 定位 Maven");
        assertFalse(run.contains("C:\\Users\\USER"), "run.bat 不得寫死使用者路徑");
        assertTrue(run.contains("call mvn javafx:run"), "run.bat 應以 call 呼叫 mvn 以便檢查結束碼");
        assertTrue(run.contains("pause"), "run.bat 失敗時應 pause 留住錯誤畫面");
        for (String name : BATS) {
            String content = Files.readString(repoRoot().resolve(name));
            assertTrue(content.contains("pause"), name + " 失敗時應 pause 留住錯誤畫面");
        }
    }
}
