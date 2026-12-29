package com.ledger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Batch BI：run-*.sh +x 自癒（腳本內 chmod＋CI step）靜態檢查。 */
public class BatchBiTest {

    /** repo 根目錄：CI 工作目錄即 repo；本地手動 runner 工作目錄為 build-libs/run。 */
    private static Path repoRoot() {
        for (Path candidate : List.of(Path.of(""), Path.of("../../java-final"))) {
            if (Files.exists(candidate.resolve("run-workstation.sh"))) {
                return candidate;
            }
        }
        return Path.of("");
    }

    private static final List<String> SCRIPTS = List.of(
            "run-system-server.sh", "run-system-admin.sh", "run-customer-server.sh",
            "run-customer-admin.sh", "run-workstation.sh");

    @Test
    @DisplayName("BI01: 五支 run-*.sh 皆含 chmod 自癒且語法標記完整")
    void bi01ScriptsSelfHeal() throws IOException {
        for (String name : SCRIPTS) {
            String content = Files.readString(repoRoot().resolve(name));
            assertTrue(content.startsWith("#!/bin/sh"), name);
            assertTrue(content.contains("chmod +x"), name + " 缺 chmod 自癒");
            assertTrue(content.contains("run-*.sh"), name);
        }
    }

    @Test
    @DisplayName("BI02: CI 含 launch scripts 自癒檢查 step")
    void bi02CiHealsScripts() throws IOException {
        String ci = Files.readString(repoRoot().resolve(".github/workflows/ci.yml"));
        assertTrue(ci.contains("Heal and check launch scripts"));
        assertTrue(ci.contains("chmod +x run-*.sh"));
        assertTrue(ci.contains("sh -n"));
    }
}
