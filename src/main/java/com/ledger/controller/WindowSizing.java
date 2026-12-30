package com.ledger.controller;

import javafx.geometry.Rectangle2D;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.stage.Screen;
import javafx.stage.Stage;

/**
 * 視窗尺寸配合螢幕可視範圍（Batch BL）。
 * 主視窗原固定 1180x800，在顯示縮放下可視寬度不足時右側被裁切
 * （2026-12-30 Win11 實機：操作員標籤與期間分頁說明被切掉）。
 * 改為 min(偏好尺寸, 主螢幕可視範圍 95%) 並置中。
 */
public final class WindowSizing {

    private WindowSizing() {
    }

    /**
     * 純函數：偏好寬高各自以可視範圍 95% 為上限。
     * 回傳 {width, height}。可視範圍非正值時退回偏好尺寸。
     */
    public static double[] fit(double preferredWidth, double preferredHeight,
                               double visualWidth, double visualHeight) {
        double width = visualWidth > 0
                ? Math.min(preferredWidth, visualWidth * 0.95) : preferredWidth;
        double height = visualHeight > 0
                ? Math.min(preferredHeight, visualHeight * 0.95) : preferredHeight;
        return new double[]{width, height};
    }

    /** 以配合可視範圍的尺寸設定 Scene 並置中。 */
    public static void setSceneFitted(Stage stage, Parent root,
                                      double preferredWidth, double preferredHeight) {
        Rectangle2D visual = Screen.getPrimary().getVisualBounds();
        double[] size = fit(preferredWidth, preferredHeight,
                visual.getWidth(), visual.getHeight());
        stage.setScene(new Scene(root, size[0], size[1]));
        stage.centerOnScreen();
    }
}
