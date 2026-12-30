package com.ledger;

import com.ledger.config.DbManager;
import com.ledger.util.HeaderFont;
import javafx.application.Application;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.stage.Stage;

public class App extends Application {

    @Override
    public void start(Stage primaryStage) throws Exception {
        // 啟動時檢查並恢復未完成的年度結帳狀態
        new com.ledger.service.YearEndClosingService().checkAndRecoverOnStartup();

        // 表頭中文字型：偵測實際存在的字型注入（CSS 字型鏈缺席不 fallback，AC 批）
        HeaderFont.install(primaryStage);

        // 啟動時進入登入畫面
        FXMLLoader loader = new FXMLLoader(getClass().getResource("/fxml/login.fxml"));
        Parent root = loader.load();

        Scene scene = new Scene(root, 420, 500);
        primaryStage.setTitle("登入 — 會計師專業記帳系統");
        primaryStage.setScene(scene);
        primaryStage.setResizable(false);
        primaryStage.show();
    }

    @Override
    public void stop() {
        DbManager.closeCurrent();
    }

    public static void main(String[] args) {
        // Batch BM：桌面單機首位租戶管理員本機建立（同機執行；
        // 密碼經 LEDGER_TENANT_ADMIN_PASSWORD 傳入，不入命令列／log。
        // 僅尚無租戶管理員時允許；桌面單機不執行工作站上限。）
        if (args.length >= 2 && "--create-tenant-admin".equals(args[0])) {
            String password = System.getenv("LEDGER_TENANT_ADMIN_PASSWORD");
            if (password == null || password.isBlank()) {
                System.err.println("須設定 LEDGER_TENANT_ADMIN_PASSWORD（至少 8 字元含字母與數字）");
                System.exit(2);
            }
            new com.ledger.service.AuthService()
                    .createFirstTenantAdmin(args[1], password, null);
            System.out.println("已建立首位租戶管理員: " + args[1].trim().toLowerCase()
                    + "（首次登入強制變更密碼）");
            return;
        }
        launch(args);
    }
}
