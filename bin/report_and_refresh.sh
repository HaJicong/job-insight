#!/usr/bin/env bash
# 节点 report_and_refresh：运行日志同步到云端 ji_ads.pipeline_run_log → 通知后端刷新缓存与内存索引 → 打印本批摘要报告块。
# 云端不可达或后端未上线时只告警，不让 Flow 失败（数据已在上一个节点落库或打包）。
source "$(dirname "$0")/env.sh"
JI_DT="$(ji_dt "${1:-}")"
ji_log start "report_and_refresh"
if [[ -n "${REFRESH_URL:-}" && -s "${REFRESH_TOKEN_FILE:-}" ]]; then
  # 令牌经 curl -K 从进程替换读入，不出现在命令行（ps 看不到）
  code="$(curl -s -o /dev/null -w '%{http_code}' --max-time 20 -X POST \
    -K <(printf 'header = "X-Internal-Token: %s"\n' "$(< "$REFRESH_TOKEN_FILE")") "$REFRESH_URL" || true)"
  [[ "$code" == 2* ]] && ji_log done "cache refresh $code" || ji_log warn "cache refresh http=$code"
else
  ji_log done "cache refresh skipped（未配置 REFRESH_URL 或令牌文件）"
fi
if [[ -s "${ADS_CNF:-}" ]] && ji_py -m jiwh.tools.load_mariadb ping --cnf "$ADS_CNF" > /dev/null 2>&1; then
  ji_py -m jiwh.tools.load_mariadb runlog --file "$JI_LOG_DIR/pipeline_run_log.tsv" --cnf "$ADS_CNF" > /dev/null \
    || ji_log warn "runlog 同步失败"
else
  ji_log warn "runlog: MariaDB 不可达，跳过"
fi
"$JI_HOME/bin/collect_report.sh" "$JI_DT" || true
