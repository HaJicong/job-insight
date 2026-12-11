#!/usr/bin/env bash
# 生成 Azkaban 项目包 run/jobinsight_azkaban.zip：只含 .project 与 .flow，把 __JI_HOME__ 换成本机仓库路径。
# 包里没有代码和任何密钥；节点命令都指向 $JI_HOME/bin 下的脚本。
source "$(dirname "$0")/env.sh"
out="$JI_HOME/run/azkaban"; rm -rf "$out"; mkdir -p "$out"
for f in "$JI_HOME"/azkaban/*; do sed "s#__JI_HOME__#$JI_HOME#g" "$f" > "$out/$(basename "$f")"; done
(cd "$out" && ji_py -m zipfile -c ../jobinsight_azkaban.zip ./*)
ji_report_begin pack_azkaban; ji_py -m zipfile -l "$JI_HOME/run/jobinsight_azkaban.zip"; ji_report_end pack_azkaban
