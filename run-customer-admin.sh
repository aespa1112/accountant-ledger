#!/bin/sh
# Batch BI：快照推送不保留執行權限（遠端 644）；以 sh 啟動任一腳本時
# 自癒同目錄 run-*.sh 的 +x，之後可直接 ./run-*.sh 執行。失敗不阻擋啟動。
for _s in "$(dirname "$0")"/run-*.sh; do [ -f "$_s" ] && chmod +x "$_s" 2>/dev/null; done
# 客戶伺服器後台（JavaFX） — Batch AZ 五單元拆分
# 連客戶伺服器（預設 ::1:8443），ADMIN／CHECKER 登入，不直連 DB
JAR="target/accountant-ledger-1.0.0-customer-admin.jar"
[ -f "$JAR" ] || JAR="accountant-ledger-1.0.0-customer-admin.jar"
if [ ! -f "$JAR" ]; then
    echo "[錯誤] 找不到 $JAR，請先執行 mvn -Prelease package -DskipTests 打包。" >&2
    exit 1
fi

exec java -jar "$JAR" "$@"
