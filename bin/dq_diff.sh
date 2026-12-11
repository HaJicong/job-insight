#!/usr/bin/env bash
# 一致性断言失败时用：bin/dq_diff.sh <salary|exp|edu|city> [dt]，输出 20 条不一致样例的报告块
source "$(dirname "$0")/env.sh"
kind="$1"; JI_DT="$(ji_dt "${2:-}")"
ji_report_begin "dq_diff $kind dt=$JI_DT"
HV_kind="$kind" "$JI_HOME/bin/run_hive.sh" warehouse/dq/dq_diff.sql "$JI_DT" 2>/dev/null | grep -vE '^\s*$'
ji_report_end dq_diff
