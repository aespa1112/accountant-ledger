package com.ledger.controller;

import com.ledger.config.SessionContext;
import com.ledger.config.TenantSecurityService;
import com.ledger.exception.BusinessException;
import com.ledger.model.OperatorRole;
import com.ledger.service.AuthService;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

import java.util.ArrayList;
import java.util.List;

public class AdminController {

    @FXML private Label adminLabel;
    @FXML private Label adminTitleLabel;
    @FXML private Label adminNoteLabel;
    @FXML private VBox personnelSection;
    @FXML private VBox tenantSection;
    @FXML private Label workstationLimitLabel;
    @FXML private TableView<AuthService.UserAccount> userTable;
    @FXML private TableColumn<AuthService.UserAccount, String> colUser;
    @FXML private TableColumn<AuthService.UserAccount, String> colDisplay;
    @FXML private TableColumn<AuthService.UserAccount, String> colRole;
    @FXML private TableColumn<AuthService.UserAccount, String> colStatus;

    @FXML private TextField tenantUsername;
    @FXML private TextField tenantIdField;
    @FXML private TextField tenantNote;
    @FXML private ListView<String> tenantGrantList;

    @FXML private TextField newUsername;
    @FXML private PasswordField newPassword;
    @FXML private TextField newDisplay;
    @FXML private ComboBox<OperatorRole> newRole;
    @FXML private Label msgLabel;
    @FXML private Label userMsgLabel;

    private final AuthService authService = new AuthService();

    @FXML
    public void initialize() {
        adminLabel.setText("目前管理員：" + SessionContext.getUserDisplay());
        showMessage("", "-fx-text-fill: #86efac;");
        // Batch BM 三層分離：會計管理員僅人員區、租戶管理員僅租戶區，
        // 各自不載入對方資料（service 層亦強制，UI 隱藏非唯一防線）。
        boolean tenantAdmin = authService.isTenantAdmin(SessionContext.getUser());
        personnelSection.setVisible(!tenantAdmin);
        personnelSection.setManaged(!tenantAdmin);
        tenantSection.setVisible(tenantAdmin);
        tenantSection.setManaged(tenantAdmin);
        adminTitleLabel.setText(tenantAdmin
                ? "租戶管理員 — 租戶授權管理"
                : "會計管理員 — 人員帳號管理");
        adminNoteLabel.setText(tenantAdmin
                ? "租戶管理員僅可管理租戶個人授權與工作站；工作站上限由系統管理員設定（唯讀），不可管理人員、不可進入記帳系統。"
                : "會計管理員僅可查詢、新增、啟用／停用人員與重設密碼；不可管理租戶授權、不可進入會計記帳系統。");
        workstationLimitLabel.setText(
                "工作站上限：由系統管理員於系統伺服器設定，經心跳下發至客戶伺服器執行；"
                        + "桌面單機不執行上限（不限）。租戶管理員唯讀，不可修改。");

        colUser.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().username()));
        colDisplay.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().displayName()));
        colRole.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().role().toChinese()));
        colStatus.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().enabled() ? "啟用" : "停用"));

        newRole.setItems(FXCollections.observableArrayList(
                OperatorRole.MAKER, OperatorRole.CHECKER, OperatorRole.AUDITOR
        ));
        newRole.setValue(OperatorRole.MAKER);
        newRole.setCellFactory(lv -> new ListCell<>() {
            @Override protected void updateItem(OperatorRole item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? "" : item.toChinese());
            }
        });
        newRole.setButtonCell(new ListCell<>() {
            @Override protected void updateItem(OperatorRole item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? "" : item.toChinese());
            }
        });

        if (tenantAdmin) {
            onListAllTenantGrants();
        } else {
            onRefresh();
        }
    }

    @FXML
    public void onRefresh() {
        try {
            List<AuthService.UserAccount> list = authService.listUsers();
            userTable.setItems(FXCollections.observableArrayList(list));
            showMessage("共 " + list.size() + " 位人員", "-fx-text-fill: #94a3b8;");
        } catch (Exception e) {
            showError(e.getMessage());
        }
    }

    @FXML
    public void onCreateUser() {
        try {
            authService.createUser(
                    newUsername.getText(),
                    newPassword.getText(),
                    newDisplay.getText(),
                    newRole.getValue(),
                    SessionContext.getUser()
            );
            newUsername.clear();
            newPassword.clear();
            newDisplay.clear();
            onRefresh();
            showMessage("新增成功", "-fx-text-fill: #86efac;");
        } catch (BusinessException e) {
            showError(e.getMessage());
        } catch (Exception e) {
            showError("新增失敗：" + e.getMessage());
        }
    }

    @FXML
    public void onEnable() {
        AuthService.UserAccount sel = userTable.getSelectionModel().getSelectedItem();
        if (sel == null) {
            showError("請先選取帳號");
            return;
        }
        try {
            authService.setEnabled(sel.username(), true, SessionContext.getUser());
            onRefresh();
            showMessage("已啟用 " + sel.username(), "-fx-text-fill: #86efac;");
        } catch (Exception e) {
            showError(e.getMessage());
        }
    }

    @FXML
    public void onDisable() {
        AuthService.UserAccount sel = userTable.getSelectionModel().getSelectedItem();
        if (sel == null) {
            showError("請先選取帳號");
            return;
        }
        try {
            authService.setEnabled(sel.username(), false, SessionContext.getUser());
            onRefresh();
            showMessage("已停用 " + sel.username(), "-fx-text-fill: #fbbf24;");
        } catch (Exception e) {
            showError(e.getMessage());
        }
    }

    @FXML
    public void onResetPassword() {
        AuthService.UserAccount sel = userTable.getSelectionModel().getSelectedItem();
        if (sel == null) {
            showError("請先選取帳號");
            return;
        }
        TextInputDialog dialog = new TextInputDialog();
        dialog.setTitle("重設密碼");
        dialog.setHeaderText("為帳號 「" + sel.username() + "」 設定新密碼");
        dialog.setContentText("新密碼：");
        dialog.showAndWait().ifPresent(pwd -> {
            try {
                authService.resetPassword(sel.username(), pwd, SessionContext.getUser());
                showMessage("已重設 " + sel.username() + " 的密碼", "-fx-text-fill: #86efac;");
            } catch (Exception e) {
                showError(e.getMessage());
            }
        });
    }


    // ---------- 租戶授權管理（B2；BM 起租戶管理員專屬）：service 層強制 TENANT_ADMIN ----------

    @FXML
    public void onRegisterTenant() {
        try {
            String tenantId = TenantSecurityService.registerTenant(
                    tenantIdField.getText(), tenantNote.getText(), SessionContext.getUser());
            showTenantSuccess("已註冊租戶 " + tenantId + "，並自動核發操作者個人授權");
            onListAllTenantGrants();
        } catch (Exception e) {
            showError("註冊租戶失敗：" + e.getMessage());
        }
    }

    @FXML
    public void onGrantTenantUser() {
        try {
            TenantSecurityService.grantUser(
                    tenantUsername.getText(), tenantIdField.getText(), SessionContext.getUser());
            showTenantSuccess("已核發 " + tenantUsername.getText().trim()
                    + " 對租戶 " + tenantIdField.getText().trim() + " 的個人授權");
            onListAllTenantGrants();
        } catch (Exception e) {
            showError("核發授權失敗：" + e.getMessage());
        }
    }

    @FXML
    public void onRevokeTenantUser() {
        try {
            TenantSecurityService.revokeUser(
                    tenantUsername.getText(), tenantIdField.getText(), SessionContext.getUser());
            showTenantSuccess("已撤銷 " + tenantUsername.getText().trim()
                    + " 對租戶 " + tenantIdField.getText().trim() + " 的個人授權");
            onListAllTenantGrants();
        } catch (Exception e) {
            showError("撤銷授權失敗：" + e.getMessage());
        }
    }

    @FXML
    public void onListUserTenants() {
        try {
            String username = tenantUsername.getText();
            List<String> tenants = TenantSecurityService.listUserTenants(
                    username, SessionContext.getUser());
            List<String> lines = new ArrayList<>();
            lines.add("使用者 " + username.trim() + " 的有效個人授權（共 " + tenants.size() + " 個租戶）：");
            for (String t : tenants) {
                lines.add("  " + username.trim().toLowerCase() + " → " + t);
            }
            tenantGrantList.setItems(FXCollections.observableArrayList(lines));
        } catch (Exception e) {
            showError("查詢授權失敗：" + e.getMessage());
        }
    }

    @FXML
    public void onListAllTenantGrants() {
        try {
            List<String> lines = new ArrayList<>();
            lines.add("已註冊租戶（tenant_acl）：");
            for (TenantSecurityService.TenantRegistration r
                    : TenantSecurityService.listTenantRegistrations(SessionContext.getUser())) {
                lines.add("  " + r.tenantId() + (r.enabled() ? "（啟用）" : "（停用）")
                        + (r.note() == null || r.note().isBlank() ? "" : " — " + r.note()));
            }
            lines.add("有效個人授權（user_tenants）：");
            List<TenantSecurityService.UserGrant> grants =
                    TenantSecurityService.listAllUserGrants(SessionContext.getUser());
            if (grants.isEmpty()) {
                lines.add("  （尚無個人授權；開啟租戶庫前須由租戶管理員逐一核發）");
            }
            for (TenantSecurityService.UserGrant g : grants) {
                lines.add("  " + g.username() + " → " + g.tenantId()
                        + "（核發者 " + g.grantedBy() + "，" + g.grantedAt() + "）");
            }
            tenantGrantList.setItems(FXCollections.observableArrayList(lines));
        } catch (Exception e) {
            showError("列出租戶授權失敗：" + e.getMessage());
        }
    }

    /** 一鍵清理舊種子 tenant_alpha／beta 殘留（BJ 批；BM 起僅租戶管理員、寫 audit）。 */
    @FXML
    public void onCleanupLegacyTenants() {
        try {
            TenantSecurityService.LegacyTenantCleanupResult r =
                    TenantSecurityService.cleanupLegacyTestTenants(SessionContext.getUser());
            showTenantSuccess("已清理 alpha/beta 殘留：停用租戶 " + r.tenantsDisabled()
                    + " 列、個人授權 " + r.userGrantsDisabled() + " 列（audit 已寫入）");
            onListAllTenantGrants();
        } catch (Exception e) {
            showError("清理 alpha/beta 殘留失敗：" + e.getMessage());
        }
    }

    private void showTenantSuccess(String msg) {
        showMessage(msg, "-fx-text-fill: #86efac;");
    }

    /**
     * 狀態訊息同時寫入「新增人員」按鈕旁（userMsgLabel）與畫面底部
     * （msgLabel，租戶區下方）：任一區操作都就近看得到結果，不必捲動
     * （Batch BL：原僅底部標籤，新增人員成敗在畫面外，看似沒反應）。
     */
    private void showMessage(String msg, String style) {
        userMsgLabel.setText(msg);
        userMsgLabel.setStyle(style);
        msgLabel.setText(msg);
        msgLabel.setStyle(style);
    }

    @FXML
    public void onLogout() {
        SessionContext.clear();
        try {
            FXMLLoader loader = new FXMLLoader(getClass().getResource("/fxml/login.fxml"));
            Parent root = loader.load();
            Stage stage = (Stage) adminLabel.getScene().getWindow();
            stage.setTitle("登入 — 會計師專業記帳系統");
            stage.setScene(new Scene(root, 420, 500));
            stage.setResizable(false);
            stage.centerOnScreen();
        } catch (Exception e) {
            showError("登出失敗：" + e.getMessage());
        }
    }

    private void showError(String msg) {
        showMessage(msg, "-fx-text-fill: #f87171;");
    }
}
