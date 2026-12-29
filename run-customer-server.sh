#!/bin/sh
# Batch BI：快照推送不保留執行權限（遠端 644）；以 sh 啟動任一腳本時
# 自癒同目錄 run-*.sh 的 +x，之後可直接 ./run-*.sh 執行。失敗不阻擋啟動。
for _s in "$(dirname "$0")"/run-*.sh; do [ -f "$_s" ] && chmod +x "$_s" 2>/dev/null; done
# 客戶伺服器（headless） — Batch AZ 五單元拆分
# 須先設定環境變數 LEDGER_SERVER_KEYSTORE_PASSWORD；區網部署設 LEDGER_SERVER_BIND
JAR="target/accountant-ledger-1.0.0-customer-server.jar"
[ -f "$JAR" ] || JAR="accountant-ledger-1.0.0-customer-server.jar"
if [ ! -f "$JAR" ]; then
    echo "[錯誤] 找不到 $JAR，請先執行 mvn -Prelease package -DskipTests 打包。" >&2
    exit 1
fi
if [ $# -eq 0 ]; then set -- 8443 data/ledger.db data/customer-server.p12; fi
exec java -jar "$JAR" "$@"
