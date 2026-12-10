-- 五层 + 交换层。所有表都是 EXTERNAL + 显式 LOCATION：
--   ① 不受 Hive 3 托管表 ACID 默认值影响；② DataX 导出直接按路径读 ORC；③ 误删表不丢数据。
CREATE DATABASE IF NOT EXISTS jobinsight_ods COMMENT '原始层' LOCATION '${hivevar:wh}/ods';
CREATE DATABASE IF NOT EXISTS jobinsight_dim COMMENT '维度层' LOCATION '${hivevar:wh}/dim';
CREATE DATABASE IF NOT EXISTS jobinsight_dwd COMMENT '明细层' LOCATION '${hivevar:wh}/dwd';
CREATE DATABASE IF NOT EXISTS jobinsight_dws COMMENT '汇总层' LOCATION '${hivevar:wh}/dws';
CREATE DATABASE IF NOT EXISTS jobinsight_ads COMMENT '应用层' LOCATION '${hivevar:wh}/ads';
CREATE DATABASE IF NOT EXISTS jobinsight_stg COMMENT 'Hive 与 Python 的 JSON Lines 交换层、种子 CSV' LOCATION '${hivevar:wh}/stg';
