-- 节点 skill_community 的后半段：Python Louvain 结果载入 ADS
INSERT OVERWRITE TABLE jobinsight_ads.ads_skill_community PARTITION (dt = '${hivevar:dt}')
SELECT scope_category, skill_id, skill_name, community_id, community_label, degree, weighted_degree, betweenness, x, y
FROM jobinsight_stg.stg_community;
