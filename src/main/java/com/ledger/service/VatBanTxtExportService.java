package com.ledger.service;

import com.ledger.exception.BusinessException;
import com.ledger.service.TaxExportService.Vat401Data;
import com.ledger.util.MoneyUtil;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 進銷項資料檔 {@code BAN.TXT}（檔名〈統編〉.TXT）匯出器（BH 批，2026-12-29）。
 *
 * <p><b>格式來源：</b>財政部《營業稅電子資料申報繳稅作業要點》第 18、20 點
 * 與附件五逐欄位置表（現行彙編；附件五見 2016-12-06 修正版、行政院公報
 * 第 22 卷第 229 期，與現行第 20 點各欄長度合計 81 吻合；2026-12-29
 * 官方查證）。固定長度 81 字元：格式代號 1–2／稅籍編號 3–11（9 位）／
 * 流水號 12–18（7 位，不得重覆，本系統依輸入順序自動編號）／資料所屬
 * 年月 19–23（民國年 3 位＋月 2 位）／買受人統編或發票訖號 24–31／
 * 銷售人統編或彙總張數 32–39／發票字軌號碼 40–49／銷售額 50–61
 * （12 位、元、左補零）／課稅別 62（1 應稅、2 零稅率、3 免稅、
 * F 作廢、D 空白未使用）／營業稅額 63–72（10 位、元、左補零）／
 * 扣抵代號 73（1–4，空白＝銷項）／空白 74–78／特種稅額稅率 79／
 * 彙加或分攤註記 80／通關方式註記 81。記錄以 CRLF 結尾、UTF-8 無 BOM
 * （內容全 ASCII；官方未明示行尾，CRLF 為選定預設）。</p>
 *
 * <p><b>定位（不可退化）：</b>{@value #BAN_POSITIONING}</p>
 *
 * <p><b>範圍與資料來源：</b>系統無逐筆發票登記簿，逐筆資料匯出時人工
 * 補充輸入（沿 S 批模式），不存 DB、不寫 log、錯誤訊息不回顯對方統編
 * 等輸入值。首批支援一般稅額格式 21–27（進項）／31–36（銷項）；
 * 28/29 海關代徵／退還、37/38 特種稅額明示拒絕；彙加／分攤（A/B）
 * 與通關註記不支援（欄位留空白）。課稅別僅 1/F/D：2 零稅率、3 免稅
 * 與 401 專營應稅定位不符，明示拒絕，且匯出須人工確認無零稅率／免稅／
 * 特種／海關資料。退回及折讓（23/24/33/34）金額以正數輸入、勾稽時
 * 扣除（官方格式無負號欄，此為推定勾稽口徑，文件揭露）。</p>
 *
 * <p><b>勾稽（推定，非官方檢核條件）：</b>銷項銷售額合計（31/32/35/36
 * 減 33/34，F/D 不計）須等於帳上銷售額、銷項稅額合計須等於帳上銷項
 * 稅額、可扣抵進項稅額合計（21/22/25/26/27 扣抵 1/2 減 23/24 扣抵
 * 1/2）須等於帳上可扣抵進項稅額；不一致整批拒絕並指出差額。進項
 * 金額與不可扣抵稅額帳上無合計來源，不勾稽（揭露）。金額非整元、
 * 超欄寬、格式代號／課稅別／扣抵代號不合法皆整批拒絕，不截斷不補零
 * 掩蓋。無逐筆資料時須明示確認，且帳上三項合計須皆為零。</p>
 */
public class VatBanTxtExportService {

    /** BAN.TXT 定位文字（UI 摘要與文件載明；檔案本身依官方格式無檔頭列）。 */
    public static final String BAN_POSITIONING =
            "進銷項資料檔格式已對照財政部《營業稅電子資料申報繳稅作業要點》第18、20點與附件五"
            + "（81字元固定長度）；仍非申報本身，財政部檢核程式前端審核與遞送不在本系統範圍，"
            + "僅供內部試算（INTERNAL_ESTIMATE_ONLY），正式申報須在財政部／國稅局官方申報系統辦理。";

    private static final Set<Integer> INPUT_FORMATS = Set.of(21, 22, 23, 24, 25, 26, 27);
    private static final Set<Integer> OUTPUT_FORMATS = Set.of(31, 32, 33, 34, 35, 36);
    private static final Set<Integer> SUMMARY_FORMATS = Set.of(26, 27);
    private static final Set<Integer> RETURN_FORMATS = Set.of(23, 24, 33, 34);
    /** 字軌號碼須為 2 碼英文字軌＋8 碼號碼之發票格式。 */
    private static final Set<Integer> INVOICE_TRACK_FORMATS =
            Set.of(21, 23, 24, 25, 31, 33, 34, 35);
    /** 買受人統編可空白之銷項格式（二聯式／免用統一發票）。 */
    private static final Set<Integer> BUYER_GUI_OPTIONAL = Set.of(32, 36);

    /**
     * 逐筆人工補充輸入（匯出時輸入，不存 DB）。
     *
     * @param taxRegistrationNo 稅籍編號（9 位數字）
     * @param confirmNoZeroExemptSpecialCustoms 人工確認無零稅率／免稅／特種／海關資料
     * @param confirmNoRecords  無逐筆資料時之明示確認
     * @param records           逐筆記錄
     */
    public record SupplementalInput(String taxRegistrationNo,
                                    boolean confirmNoZeroExemptSpecialCustoms,
                                    boolean confirmNoRecords,
                                    List<BanRecord> records) {
        public SupplementalInput {
            records = records == null ? List.of() : List.copyOf(records);
        }
    }

    /**
     * 逐筆記錄（金額以分計、整元；退回及折讓以正數登錄）。
     *
     * @param formatCode    格式代號 21–27／31–36
     * @param rocYearMonth  資料所屬年月（民國年*100+月，須屬申報期別兩月之一）
     * @param counterparty  對方統編（8 碼）；26/27 彙總為彙總張數；32/36 可空白
     * @param invoiceNo     發票字軌號碼（10 碼）或其它憑證號碼（≤10 碼文數字）；26/27 空白
     * @param salesMinor    銷售額（分）
     * @param taxMinor      營業稅額（分）
     * @param taxCategory   課稅別 1／F／D
     * @param deductionCode 扣抵代號 1–4（進項）；銷項空白
     */
    public record BanRecord(int formatCode, int rocYearMonth, String counterparty,
                            String invoiceNo, long salesMinor, long taxMinor,
                            String taxCategory, String deductionCode) {
    }

    /** 官方檔名：統一編號 + {@code .TXT}。 */
    public static String fileName(String gui) {
        if (gui == null || !gui.trim().matches("\\d{8}")) {
            throw new BusinessException("營業人統一編號格式無效（須為 8 碼數字），無法產生 BAN.TXT 檔名");
        }
        return gui.trim() + ".TXT";
    }

    /**
     * 產生 BAN.TXT 內容（每筆 81 字元、CRLF 結尾）。
     * 任一驗證／勾稽失敗整批拒絕，不產生部分內容。
     */
    public String exportBanTxt(Vat401Data data, SupplementalInput supp) {
        if (data == null) {
            throw new BusinessException("401 申報資料不可為空");
        }
        if (supp == null) {
            throw new BusinessException("BAN.TXT 人工補充輸入不可為空（逐筆資料帳上無來源，須匯出時輸入）");
        }
        requireGui(data.gui());
        String ownGui = data.gui().trim();
        if (data.rocYear() < 100 || data.rocYear() > 200) {
            throw new BusinessException("申報民國年無效: " + data.rocYear());
        }
        if (data.biMonthlyPeriod() < 1 || data.biMonthlyPeriod() > 6) {
            throw new BusinessException("申報期別無效（須為 1~6 期）: " + data.biMonthlyPeriod());
        }
        String taxReg = trim(supp.taxRegistrationNo());
        if (!taxReg.matches("\\d{9}")) {
            throw new BusinessException("稅籍編號格式無效（須為 9 位數字）");
        }
        if (!supp.confirmNoZeroExemptSpecialCustoms()) {
            throw new BusinessException("未人工明示確認無零稅率／免稅／特種稅額／海關代徵資料："
                    + "本批僅支援一般稅額格式 21–27／31–36，未確認不得匯出（INTERNAL_ESTIMATE_ONLY）");
        }
        long bookSales = bookYuan(data.salesMinor(), "帳上銷售額");
        long bookOutputTax = bookYuan(data.outputVatMinor(), "帳上銷項稅額");
        long bookInputTax = bookYuan(data.deductibleInputVatMinor(), "帳上可扣抵進項稅額");

        List<BanRecord> records = supp.records();
        if (records.isEmpty()) {
            if (!supp.confirmNoRecords()) {
                throw new BusinessException("無逐筆進銷項資料：未填逐筆不得默默產出空檔，"
                        + "請逐筆輸入，或明示確認本期無逐筆資料後匯出");
            }
            if (bookSales != 0 || bookOutputTax != 0 || bookInputTax != 0) {
                throw new BusinessException("明示無逐筆資料但帳上合計非零（銷售額 " + bookSales
                        + " 元、銷項稅額 " + bookOutputTax + " 元、可扣抵進項稅額 "
                        + bookInputTax + " 元），勾稽不一致，整批拒絕");
            }
            return "";
        }
        if (supp.confirmNoRecords()) {
            throw new BusinessException("已輸入逐筆資料，不得同時明示確認無逐筆資料");
        }
        if (records.size() > 9_999_999) {
            throw new BusinessException("逐筆筆數超過流水號欄寬（7 位），整批拒絕");
        }

        int monthA = data.biMonthlyPeriod() * 2 - 1;
        int monthB = data.biMonthlyPeriod() * 2;
        long salesSum = 0;
        long outputTaxSum = 0;
        long deductibleInputTaxSum = 0;
        StringBuilder sb = new StringBuilder(records.size() * 83);
        for (int i = 0; i < records.size(); i++) {
            BanRecord r = records.get(i);
            String at = "第 " + (i + 1) + " 筆：";
            if (r == null) {
                throw new BusinessException(at + "逐筆記錄不可為空");
            }
            int fmt = r.formatCode();
            if (fmt == 28 || fmt == 29 || fmt == 37 || fmt == 38) {
                throw new BusinessException(at + "格式代號 " + fmt
                        + "（海關代徵／退還或特種稅額）本批不支援，整批拒絕（INTERNAL_ESTIMATE_ONLY）");
            }
            boolean input = INPUT_FORMATS.contains(fmt);
            if (!input && !OUTPUT_FORMATS.contains(fmt)) {
                throw new BusinessException(at + "格式代號無效: " + fmt + "（須為 21–27 或 31–36）");
            }
            int rocYear = r.rocYearMonth() / 100;
            int month = r.rocYearMonth() % 100;
            if (rocYear != data.rocYear() || (month != monthA && month != monthB)) {
                throw new BusinessException(at + "資料所屬年月不屬申報期別（民國" + data.rocYear()
                        + "年第" + data.biMonthlyPeriod() + "期，須為 " + monthA + " 或 " + monthB + " 月）");
            }
            String category = trim(r.taxCategory()).toUpperCase(Locale.ROOT);
            if ("2".equals(category) || "3".equals(category)) {
                throw new BusinessException(at + "課稅別 " + category
                        + "（零稅率／免稅）與 401 專營應稅定位不符，本批不支援，整批拒絕");
            }
            if (!"1".equals(category) && !"F".equals(category) && !"D".equals(category)) {
                throw new BusinessException(at + "課稅別無效（須為 1 應稅、F 作廢或 D 空白未使用）");
            }
            long sales = wholeYuanNonNegative(r.salesMinor(), at + "銷售額");
            long tax = wholeYuanNonNegative(r.taxMinor(), at + "營業稅額");
            boolean voidOrBlank = !"1".equals(category);
            if (voidOrBlank && (sales != 0 || tax != 0)) {
                throw new BusinessException(at + "課稅別 " + category
                        + "（作廢／空白未使用）銷售額與稅額須為零");
            }
            String deduction = trim(r.deductionCode());
            if (input && !voidOrBlank) {
                if (!deduction.matches("[1-4]")) {
                    throw new BusinessException(at + "進項扣抵代號無效（須為 1 可扣抵進貨費用、"
                            + "2 可扣抵固定資產、3 不可扣抵進貨費用或 4 不可扣抵固定資產）");
                }
            } else if (!deduction.isEmpty()) {
                throw new BusinessException(at + (input
                        ? "作廢／空白未使用進項扣抵代號須留空白"
                        : "銷項扣抵代號須留空白"));
            }

            String buyerField;
            String sellerField;
            String counterparty = trim(r.counterparty());
            if (SUMMARY_FORMATS.contains(fmt)) {
                long count;
                try {
                    count = Long.parseLong(counterparty);
                } catch (NumberFormatException e) {
                    throw new BusinessException(at + "彙總格式 " + fmt + " 對方欄須為彙總張數（正整數）", e);
                }
                if (count <= 0) {
                    throw new BusinessException(at + "彙總張數須為正整數");
                }
                buyerField = " ".repeat(8);
                sellerField = unsigned(count, 8, at + "彙總張數");
            } else if (input) {
                requireCounterpartyGui(counterparty, at);
                buyerField = ownGui;
                sellerField = counterparty;
            } else {
                if (counterparty.isEmpty() && BUYER_GUI_OPTIONAL.contains(fmt)) {
                    buyerField = " ".repeat(8);
                } else {
                    requireCounterpartyGui(counterparty, at);
                    buyerField = counterparty;
                }
                sellerField = ownGui;
            }

            String invoice = trim(r.invoiceNo()).toUpperCase(Locale.ROOT);
            String invoiceField;
            if (SUMMARY_FORMATS.contains(fmt)) {
                if (!invoice.isEmpty()) {
                    throw new BusinessException(at + "彙總格式 " + fmt + " 發票字軌號碼欄須留空白");
                }
                invoiceField = " ".repeat(10);
            } else if (INVOICE_TRACK_FORMATS.contains(fmt)) {
                if (!invoice.matches("[A-Z]{2}\\d{8}")) {
                    throw new BusinessException(at + "發票字軌號碼格式無效（須為 2 碼英文字軌＋8 碼號碼）");
                }
                invoiceField = invoice;
            } else {
                if (!invoice.matches("[A-Z0-9]{1,10}")) {
                    throw new BusinessException(at + "憑證號碼格式無效（須為 1–10 碼文數字）");
                }
                invoiceField = invoice + " ".repeat(10 - invoice.length());
            }

            if (!voidOrBlank) {
                long sign = RETURN_FORMATS.contains(fmt) ? -1 : 1;
                if (input) {
                    if ("1".equals(deduction) || "2".equals(deduction)) {
                        deductibleInputTaxSum += sign * tax;
                    }
                } else {
                    salesSum += sign * sales;
                    outputTaxSum += sign * tax;
                }
            }

            String line = String.format(Locale.ROOT, "%02d", fmt)
                    + taxReg
                    + String.format(Locale.ROOT, "%07d", i + 1)
                    + String.format(Locale.ROOT, "%03d%02d", rocYear, month)
                    + buyerField
                    + sellerField
                    + invoiceField
                    + unsigned(sales, 12, at + "銷售額")
                    + category
                    + unsigned(tax, 10, at + "營業稅額")
                    + (deduction.isEmpty() ? " " : deduction)
                    + " ".repeat(8); // 74–78 空白、79 特種稅率、80 彙加分攤、81 通關註記皆空白
            if (line.length() != 81) {
                throw new IllegalStateException("BAN.TXT 記錄長度須為 81，實際 " + line.length());
            }
            sb.append(line).append("\r\n");
        }

        reconcile("銷項銷售額", salesSum, bookSales);
        reconcile("銷項稅額", outputTaxSum, bookOutputTax);
        reconcile("可扣抵進項稅額", deductibleInputTaxSum, bookInputTax);
        return sb.toString();
    }

    /** 寫入指定檔案（UTF-8 無 BOM）。 */
    public void exportBanTxtToFile(Vat401Data data, SupplementalInput supp, Path targetFile)
            throws IOException {
        String content = exportBanTxt(data, supp);
        if (targetFile == null) {
            throw new BusinessException("匯出目標檔案路徑不可為空");
        }
        if (targetFile.getParent() != null) {
            Files.createDirectories(targetFile.getParent());
        }
        Files.write(targetFile, content.getBytes(StandardCharsets.UTF_8));
    }

    /** 寫入目錄，檔名為統編 + {@code .TXT}，回傳實際路徑。 */
    public Path exportBanTxtToDirectory(Vat401Data data, SupplementalInput supp, Path directory)
            throws IOException {
        if (directory == null) {
            throw new BusinessException("匯出目錄不可為空");
        }
        Path target = directory.resolve(fileName(data == null ? null : data.gui()));
        exportBanTxtToFile(data, supp, target);
        return target;
    }

    /**
     * 解析 UI 人工補充文字：表頭鍵 {@code 稅籍編號=}、{@code 確認無零稅率免稅特種海關=是}、
     * {@code 確認無逐筆=是}；逐筆每行 8 欄 {@code |} 分隔——
     * 格式代號|年月（民國年3位+月2位，如 11401）|對方統編或彙總張數|
     * 發票字軌號碼|銷售額（元）|營業稅額（元）|課稅別（1/F/D）|扣抵代號（進項1-4、銷項空白）。
     * 空行與 {@code #} 說明行略過；解析錯誤指出行號，不回顯輸入值。
     */
    public SupplementalInput parseSupplementalText(String text) {
        if (text == null || text.isBlank()) {
            throw new BusinessException("BAN.TXT 人工補充輸入不可為空（逐筆資料帳上無來源，須匯出時輸入）");
        }
        String taxReg = null;
        boolean confirmNoZero = false;
        boolean confirmNoRecords = false;
        List<BanRecord> records = new ArrayList<>();
        String[] lines = text.split("\\R", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            String prefix = "第 " + (i + 1) + " 行：";
            if (line.startsWith("稅籍編號=")) {
                if (taxReg != null) {
                    throw new BusinessException(prefix + "稅籍編號重複填寫");
                }
                taxReg = line.substring("稅籍編號=".length()).trim();
            } else if (line.startsWith("確認無零稅率免稅特種海關=")) {
                confirmNoZero = parseYes(line.substring("確認無零稅率免稅特種海關=".length()), prefix);
            } else if (line.startsWith("確認無逐筆=")) {
                confirmNoRecords = parseYes(line.substring("確認無逐筆=".length()), prefix);
            } else {
                String[] parts = line.split("\\|", -1);
                if (parts.length != 8) {
                    throw new BusinessException(prefix + "逐筆格式須為 8 欄 | 分隔：格式代號|年月|"
                            + "對方統編或彙總張數|發票字軌號碼|銷售額(元)|營業稅額(元)|課稅別|扣抵代號");
                }
                for (int j = 0; j < parts.length; j++) {
                    parts[j] = parts[j].trim();
                }
                int formatCode;
                int yearMonth;
                try {
                    formatCode = Integer.parseInt(parts[0]);
                    yearMonth = Integer.parseInt(parts[1]);
                } catch (NumberFormatException e) {
                    throw new BusinessException(prefix + "格式代號與年月須為整數（年月如 11401）", e);
                }
                long salesMinor;
                long taxMinor;
                try {
                    salesMinor = MoneyUtil.toMinor(parts[4]);
                    taxMinor = MoneyUtil.toMinor(parts[5]);
                } catch (RuntimeException e) {
                    throw new BusinessException(prefix + "銷售額／營業稅額格式錯誤（元）", e);
                }
                records.add(new BanRecord(formatCode, yearMonth, parts[2], parts[3],
                        salesMinor, taxMinor, parts[6], parts[7]));
            }
        }
        return new SupplementalInput(taxReg, confirmNoZero, confirmNoRecords, records);
    }

    private static boolean parseYes(String value, String prefix) {
        String v = value.trim();
        if ("是".equals(v) || "Y".equalsIgnoreCase(v)) {
            return true;
        }
        throw new BusinessException(prefix + "確認欄須填「是」");
    }

    private static void reconcile(String label, long detailSum, long bookYuan) {
        if (detailSum != bookYuan) {
            throw new BusinessException("逐筆" + label + "合計與帳上" + label + "勾稽不一致：逐筆合計 "
                    + detailSum + " 元、帳上合計 " + bookYuan + " 元，差額 "
                    + (detailSum - bookYuan) + " 元，整批拒絕");
        }
    }

    private static void requireCounterpartyGui(String gui, String at) {
        if (!gui.matches("\\d{8}")) {
            throw new BusinessException(at + "對方統一編號格式無效（須為 8 碼數字）");
        }
        if (!new TaiwanTaxComplianceService().isValidGuiNumber(gui)) {
            throw new BusinessException(at + "對方統一編號未通過檢查碼驗證");
        }
    }

    private static void requireGui(String gui) {
        if (gui == null || !gui.trim().matches("\\d{8}")) {
            throw new BusinessException("營業人統一編號格式無效（須為 8 碼數字）");
        }
        if (!new TaiwanTaxComplianceService().isValidGuiNumber(gui.trim())) {
            throw new BusinessException("營業人統一編號未通過檢查碼驗證");
        }
    }

    private static long bookYuan(long minor, String label) {
        if (minor < 0) {
            throw new BusinessException(label + "不可為負（" + minor + " 分）");
        }
        return wholeYuanNonNegative(minor, label);
    }

    private static long wholeYuanNonNegative(long minor, String label) {
        if (minor < 0) {
            throw new BusinessException(label + "不可為負（退回及折讓以正數登錄，勾稽時扣除）");
        }
        if (minor % 100 != 0) {
            throw new BusinessException(label + "非整元（" + minor
                    + " 分）：BAN.TXT 金額以整元登錄，拒絕匯出且不四捨五入（INTERNAL_ESTIMATE_ONLY）");
        }
        return minor / 100;
    }

    private static String unsigned(long value, int width, String label) {
        String digits = Long.toString(value);
        if (digits.length() > width) {
            throw new BusinessException(label + "超過欄寬 " + width + " 位，拒絕截斷匯出");
        }
        return "0".repeat(width - digits.length()) + digits;
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }
}
