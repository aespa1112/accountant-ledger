package com.ledger;

import com.ledger.exception.BusinessException;
import com.ledger.service.TaxExportService.Vat401Data;
import com.ledger.service.VatBanTxtExportService;
import com.ledger.service.VatBanTxtExportService.BanRecord;
import com.ledger.service.VatBanTxtExportService.SupplementalInput;
import com.ledger.util.MoneyUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * BH 批：BAN.TXT 進銷項資料檔匯出測試（附件五 81 字元、逐筆人工輸入、
 * 與 401 帳上合計勾稽拒絕）。帳上合計：銷售額 1,000,000 元、銷項稅額
 * 50,000、可扣抵進項稅額 30,000，民國 115 年第 2 期（3–4 月）。
 */
public class VatBanTxtExportTest {

    private final VatBanTxtExportService exporter = new VatBanTxtExportService();

    private Vat401Data book() {
        return new Vat401Data("22099131", "測試商行", 115, 2,
                MoneyUtil.toMinor("1000000"), MoneyUtil.toMinor("50000"),
                MoneyUtil.toMinor("30000"), MoneyUtil.toMinor("5000"),
                MoneyUtil.toMinor("15000"), 0L);
    }

    private List<BanRecord> okRecords() {
        return List.of(
                // 銷項三聯式 1,100,000／55,000，退回折讓 100,000／5,000 → 淨 1,000,000／50,000
                new BanRecord(31, 11503, "04595257", "AB12345678",
                        MoneyUtil.toMinor("1100000"), MoneyUtil.toMinor("55000"), "1", ""),
                new BanRecord(33, 11504, "04595257", "AB12345679",
                        MoneyUtil.toMinor("100000"), MoneyUtil.toMinor("5000"), "1", ""),
                // 進項三聯式可扣抵 30,000；不可扣抵一筆不入勾稽
                new BanRecord(21, 11503, "04595257", "CD87654321",
                        MoneyUtil.toMinor("600000"), MoneyUtil.toMinor("30000"), "1", "1"),
                new BanRecord(22, 11504, "04595257", "XXA1",
                        MoneyUtil.toMinor("20000"), MoneyUtil.toMinor("1000"), "1", "3"),
                // 作廢發票零金額不入勾稽
                new BanRecord(31, 11504, "04595257", "AB12345680", 0L, 0L, "F", ""));
    }

    private SupplementalInput okSupp() {
        return new SupplementalInput("123456789", true, false, okRecords());
    }

    @Test
    @DisplayName("BH: 81 字元逐欄位置、流水號、買賣方統編位置、左補零、CRLF")
    void banBasicFormat() {
        String content = exporter.exportBanTxt(book(), okSupp());
        String[] lines = content.split("\r\n", -1);
        assertEquals(6, lines.length); // 5 筆 + 結尾空字串
        assertEquals("", lines[5]);
        for (int i = 0; i < 5; i++) {
            assertEquals(81, lines[i].length(), "第 " + (i + 1) + " 筆須為 81 字元");
        }
        String first = lines[0];
        assertEquals("31", first.substring(0, 2));
        assertEquals("123456789", first.substring(2, 11));
        assertEquals("0000001", first.substring(11, 18));
        assertEquals("11503", first.substring(18, 23));
        assertEquals("04595257", first.substring(23, 31)); // 買受人
        assertEquals("22099131", first.substring(31, 39)); // 銷售人（本營業人）
        assertEquals("AB12345678", first.substring(39, 49));
        assertEquals("000001100000", first.substring(49, 61));
        assertEquals("1", first.substring(61, 62));
        assertEquals("0000055000", first.substring(62, 72));
        assertEquals(" ", first.substring(72, 73)); // 銷項扣抵代號空白
        assertEquals(" ".repeat(8), first.substring(73, 81));
        String input = lines[2];
        assertEquals("22099131", input.substring(23, 31)); // 買受人（本營業人）
        assertEquals("04595257", input.substring(31, 39)); // 銷售人
        assertEquals("1", input.substring(72, 73));
        assertEquals("0000003", input.substring(11, 18));
        assertFalse(content.contains("\n\n"));
        assertTrue(VatBanTxtExportService.BAN_POSITIONING.contains("INTERNAL_ESTIMATE_ONLY"));
    }

    @Test
    @DisplayName("BH: 彙總格式 26 彙總張數欄、二聯式 32 買受人可空白")
    void summaryAndOptionalBuyer() {
        Vat401Data small = new Vat401Data("22099131", "測試商行", 115, 2,
                MoneyUtil.toMinor("100000"), MoneyUtil.toMinor("5000"),
                MoneyUtil.toMinor("500"), 0L, MoneyUtil.toMinor("4500"), 0L);
        var supp = new SupplementalInput("123456789", true, false, List.of(
                new BanRecord(32, 11503, "", "EF11111111",
                        MoneyUtil.toMinor("100000"), MoneyUtil.toMinor("5000"), "1", ""),
                new BanRecord(26, 11504, "120", "",
                        MoneyUtil.toMinor("10000"), MoneyUtil.toMinor("500"), "1", "1")));
        String[] lines = exporter.exportBanTxt(small, supp).split("\r\n", -1);
        assertEquals(" ".repeat(8), lines[0].substring(23, 31));
        assertEquals(" ".repeat(8), lines[1].substring(23, 31));
        assertEquals("00000120", lines[1].substring(31, 39));
        assertEquals(" ".repeat(10), lines[1].substring(39, 49));
    }

    @Test
    @DisplayName("BH: 勾稽不一致（銷項銷售額／銷項稅額／可扣抵進項）整批拒絕並指出差額")
    void reconciliationRejects() {
        var salesOff = new java.util.ArrayList<>(okRecords());
        salesOff.set(0, new BanRecord(31, 11503, "04595257", "AB12345678",
                MoneyUtil.toMinor("1100001"), MoneyUtil.toMinor("55000"), "1", ""));
        BusinessException e1 = assertThrows(BusinessException.class,
                () -> exporter.exportBanTxt(book(),
                        new SupplementalInput("123456789", true, false, salesOff)));
        assertTrue(e1.getMessage().contains("銷項銷售額") && e1.getMessage().contains("差額 1"));

        var inputOff = new java.util.ArrayList<>(okRecords());
        inputOff.set(2, new BanRecord(21, 11503, "04595257", "CD87654321",
                MoneyUtil.toMinor("600000"), MoneyUtil.toMinor("29999"), "1", "1"));
        BusinessException e2 = assertThrows(BusinessException.class,
                () -> exporter.exportBanTxt(book(),
                        new SupplementalInput("123456789", true, false, inputOff)));
        assertTrue(e2.getMessage().contains("可扣抵進項稅額") && e2.getMessage().contains("差額 -1"));
    }

    @Test
    @DisplayName("BH: 未確認無零稅率免稅特種海關／無逐筆未明示／明示無逐筆但帳上非零皆拒絕")
    void confirmationsRequired() {
        assertThrows(BusinessException.class, () -> exporter.exportBanTxt(book(),
                new SupplementalInput("123456789", false, false, okRecords())));
        assertThrows(BusinessException.class, () -> exporter.exportBanTxt(book(),
                new SupplementalInput("123456789", true, false, List.of())));
        assertThrows(BusinessException.class, () -> exporter.exportBanTxt(book(),
                new SupplementalInput("123456789", true, true, List.of())));
        Vat401Data zero = new Vat401Data("22099131", "測試商行", 115, 2,
                0L, 0L, 0L, 0L, 0L, 0L);
        assertEquals("", exporter.exportBanTxt(zero,
                new SupplementalInput("123456789", true, true, List.of())));
    }

    @Test
    @DisplayName("BH: 海關／特種格式、零稅率免稅課稅別、期別外年月、扣抵代號錯誤皆拒絕")
    void unsupportedRejects() {
        for (int fmt : List.of(28, 29, 37, 38)) {
            var recs = List.of(new BanRecord(fmt, 11503, "04595257", "AB12345678",
                    0L, 0L, "1", fmt < 30 ? "1" : ""));
            BusinessException e = assertThrows(BusinessException.class,
                    () -> exporter.exportBanTxt(book(),
                            new SupplementalInput("123456789", true, false, recs)));
            assertTrue(e.getMessage().contains("不支援"), e.getMessage());
        }
        for (String cat : List.of("2", "3")) {
            var recs = List.of(new BanRecord(31, 11503, "04595257", "AB12345678",
                    MoneyUtil.toMinor("1000000"), 0L, cat, ""));
            assertThrows(BusinessException.class, () -> exporter.exportBanTxt(book(),
                    new SupplementalInput("123456789", true, false, recs)));
        }
        var wrongMonth = List.of(new BanRecord(31, 11505, "04595257", "AB12345678",
                MoneyUtil.toMinor("1000000"), MoneyUtil.toMinor("50000"), "1", ""));
        assertThrows(BusinessException.class, () -> exporter.exportBanTxt(book(),
                new SupplementalInput("123456789", true, false, wrongMonth)));
        var badDeduction = List.of(new BanRecord(21, 11503, "04595257", "CD87654321",
                MoneyUtil.toMinor("600000"), MoneyUtil.toMinor("30000"), "1", ""));
        assertThrows(BusinessException.class, () -> exporter.exportBanTxt(book(),
                new SupplementalInput("123456789", true, false, badDeduction)));
        var salesDeduction = List.of(new BanRecord(31, 11503, "04595257", "AB12345678",
                MoneyUtil.toMinor("1000000"), MoneyUtil.toMinor("50000"), "1", "1"));
        assertThrows(BusinessException.class, () -> exporter.exportBanTxt(book(),
                new SupplementalInput("123456789", true, false, salesDeduction)));
    }

    @Test
    @DisplayName("BH: 非整元、負數、超欄寬、統編檢查碼、字軌格式皆拒絕且不回顯對方統編")
    void valueValidationAndNoEcho() {
        var fractional = List.of(new BanRecord(31, 11503, "04595257", "AB12345678",
                100_000_050L, MoneyUtil.toMinor("50000"), "1", ""));
        assertThrows(BusinessException.class, () -> exporter.exportBanTxt(book(),
                new SupplementalInput("123456789", true, false, fractional)));
        var negative = List.of(new BanRecord(33, 11503, "04595257", "AB12345678",
                -100L, 0L, "1", ""));
        assertThrows(BusinessException.class, () -> exporter.exportBanTxt(book(),
                new SupplementalInput("123456789", true, false, negative)));
        var badGui = List.of(new BanRecord(31, 11503, "22099132", "AB12345678",
                MoneyUtil.toMinor("1000000"), MoneyUtil.toMinor("50000"), "1", ""));
        BusinessException e = assertThrows(BusinessException.class,
                () -> exporter.exportBanTxt(book(),
                        new SupplementalInput("123456789", true, false, badGui)));
        assertFalse(e.getMessage().contains("22099132"), "錯誤訊息不得回顯對方統編");
        var badTrack = List.of(new BanRecord(31, 11503, "04595257", "12345678",
                MoneyUtil.toMinor("1000000"), MoneyUtil.toMinor("50000"), "1", ""));
        assertThrows(BusinessException.class, () -> exporter.exportBanTxt(book(),
                new SupplementalInput("123456789", true, false, badTrack)));
    }

    @Test
    @DisplayName("BH: 文字解析（表頭鍵＋逐筆 8 欄）與檔名／寫檔 UTF-8 無 BOM")
    void parseAndWrite(@TempDir Path dir) throws Exception {
        String text = """
                # 逐筆輸入
                稅籍編號=123456789
                確認無零稅率免稅特種海關=是
                31|11503|04595257|AB12345678|1100000|55000|1|
                33|11504|04595257|AB12345679|100000|5000|1|
                21|11503|04595257|CD87654321|600000|30000|1|1
                """;
        SupplementalInput supp = exporter.parseSupplementalText(text);
        assertEquals(3, supp.records().size());
        String content = exporter.exportBanTxt(book(), supp);
        assertEquals(3, content.split("\r\n", -1).length - 1);
        assertEquals("22099131.TXT", VatBanTxtExportService.fileName("22099131"));
        Path out = exporter.exportBanTxtToDirectory(book(), supp, dir);
        assertEquals("22099131.TXT", out.getFileName().toString());
        byte[] bytes = Files.readAllBytes(out);
        assertFalse(bytes.length >= 3 && bytes[0] == (byte) 0xEF, "不得含 BOM");
        assertEquals(content, new String(bytes, StandardCharsets.UTF_8));
        BusinessException e = assertThrows(BusinessException.class,
                () -> exporter.parseSupplementalText("31|11503|04595257"));
        assertTrue(e.getMessage().contains("第 1 行"));
        assertFalse(e.getMessage().contains("04595257"));
    }
}
