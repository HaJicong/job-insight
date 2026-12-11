-- 节点 ads_skill：维度③ 技能排行、共现关联规则、技能市场画像（S1），并为社区发现节点写出共现边。

-- 技能排行：全量（ALL）与各类别；pen / req / prem 直接取 dws_group_skill_stat，每个范围保留前 200
INSERT OVERWRITE TABLE jobinsight_ads.ads_skill_rank PARTITION (dt = '${hivevar:dt}')
SELECT scope_category, skill_id, skill_name, category_l1, emerging_group, job_cnt, n_group, pen, req_ratio, median_with, prem, rn
FROM (
  SELECT IF(g.group_type = 'ALL', 'ALL', g.job_category) AS scope_category, g.skill_id, s.skill_name, s.category_l1, s.emerging_group,
         g.job_cnt, g.n_group, g.pen, g.req_ratio, g.median_with, g.prem,
         CAST(row_number() OVER (PARTITION BY g.group_type, g.group_key ORDER BY g.pen DESC, g.job_cnt DESC, g.skill_id) AS INT) AS rn
  FROM (SELECT * FROM jobinsight_dws.dws_group_skill_stat WHERE dt = '${hivevar:dt}' AND group_type IN ('ALL', 'category')) g
  JOIN (SELECT * FROM jobinsight_dim.dim_skill WHERE dt = '${hivevar:dt}') s ON s.skill_id = g.skill_id
) x WHERE rn <= 200;

-- 共现：support = pair/N，conf(a→b) = pair/cnt(a)，lift = pair·N/(cnt(a)·cnt(b))；只留 pair 达阈值且 lift > 1，每个范围前 400 条
INSERT OVERWRITE TABLE jobinsight_ads.ads_skill_cooccur PARTITION (dt = '${hivevar:dt}')
SELECT scope, skill_a, skill_b, a_name, b_name, pair_cnt, support, conf_ab, conf_ba, lift FROM (
  SELECT p.scope, p.skill_a, p.skill_b, sa.skill_name AS a_name, sb.skill_name AS b_name, p.pair_cnt,
         round(p.pair_cnt / a.n_group, 6) AS support, round(p.pair_cnt / a.job_cnt, 6) AS conf_ab,
         round(p.pair_cnt / b.job_cnt, 6) AS conf_ba, round(p.pair_cnt * a.n_group / (a.job_cnt * b.job_cnt), 4) AS lift,
         row_number() OVER (PARTITION BY p.scope ORDER BY p.pair_cnt DESC, p.skill_a, p.skill_b) AS rn
  FROM (
    SELECT 'ALL' AS scope, skill_a, skill_b, sum(pair_cnt) AS pair_cnt FROM jobinsight_dws.dws_skill_pair WHERE dt = '${hivevar:dt}' GROUP BY skill_a, skill_b
    UNION ALL
    SELECT job_category, skill_a, skill_b, pair_cnt FROM jobinsight_dws.dws_skill_pair WHERE dt = '${hivevar:dt}'
  ) p
  JOIN (SELECT IF(group_type = 'ALL', 'ALL', job_category) AS scope, skill_id, job_cnt, n_group FROM jobinsight_dws.dws_group_skill_stat
        WHERE dt = '${hivevar:dt}' AND group_type IN ('ALL', 'category')) a ON a.scope = p.scope AND a.skill_id = p.skill_a
  JOIN (SELECT IF(group_type = 'ALL', 'ALL', job_category) AS scope, skill_id, job_cnt FROM jobinsight_dws.dws_group_skill_stat
        WHERE dt = '${hivevar:dt}' AND group_type IN ('ALL', 'category')) b ON b.scope = p.scope AND b.skill_id = p.skill_b
  JOIN (SELECT skill_id, skill_name FROM jobinsight_dim.dim_skill WHERE dt = '${hivevar:dt}') sa ON sa.skill_id = p.skill_a
  JOIN (SELECT skill_id, skill_name FROM jobinsight_dim.dim_skill WHERE dt = '${hivevar:dt}') sb ON sb.skill_id = p.skill_b
  WHERE p.pair_cnt >= IF(p.scope = 'ALL', ${hivevar:min_pair_all}, ${hivevar:min_pair_cat})
    AND p.pair_cnt * a.n_group > a.job_cnt * b.job_cnt
) x WHERE rn <= 400;

-- 交换：共现边 + 两端渗透率 → Python 社区发现
INSERT OVERWRITE TABLE jobinsight_stg.stg_cooccur
SELECT c.scope_category, c.skill_a, c.skill_b, c.a_name, c.b_name, ra.pen, rb.pen, c.pair_cnt, c.lift
FROM (SELECT * FROM jobinsight_ads.ads_skill_cooccur WHERE dt = '${hivevar:dt}') c
JOIN (SELECT IF(group_type = 'ALL', 'ALL', job_category) AS scope, skill_id, pen FROM jobinsight_dws.dws_group_skill_stat
      WHERE dt = '${hivevar:dt}' AND group_type IN ('ALL', 'category')) ra ON ra.scope = c.scope_category AND ra.skill_id = c.skill_a
JOIN (SELECT IF(group_type = 'ALL', 'ALL', job_category) AS scope, skill_id, pen FROM jobinsight_dws.dws_group_skill_stat
      WHERE dt = '${hivevar:dt}' AND group_type IN ('ALL', 'category')) rb ON rb.scope = c.scope_category AND rb.skill_id = c.skill_b;

-- S1 技能市场画像：一行一技能（全量口径）+ 类别/城市/共现 Top5
INSERT OVERWRITE TABLE jobinsight_ads.ads_skill_market_profile PARTITION (dt = '${hivevar:dt}')
SELECT g.skill_id, s.skill_name, s.category_l1, s.category_l1_cn, s.emerging_group, s.learn_cost,
       g.job_cnt, g.pen, g.req_ratio, g.median_with, g.prem, round(f.fresh_cnt / f.job_cnt, 6),
       coalesce(tc.items, '[]'), coalesce(tcity.items, '[]'), coalesce(tco.items, '[]')
FROM (SELECT * FROM jobinsight_dws.dws_group_skill_stat WHERE dt = '${hivevar:dt}' AND group_type = 'ALL') g
JOIN (SELECT * FROM jobinsight_dim.dim_skill WHERE dt = '${hivevar:dt}') s ON s.skill_id = g.skill_id
LEFT JOIN (SELECT skill_id, sum(job_cnt) AS job_cnt, sum(fresh_cnt) AS fresh_cnt FROM jobinsight_dws.dws_skill_agg
           WHERE dt = '${hivevar:dt}' GROUP BY skill_id) f ON f.skill_id = g.skill_id
LEFT JOIN (
  SELECT skill_id, concat('[', regexp_replace(concat_ws(',', sort_array(collect_list(concat(lpad(CAST(rn AS STRING), 3, '0'), '#', item)))),
                                             '(^|,)[0-9]{3}#', '$1'), ']') AS items
  FROM (SELECT x.skill_id, x.rn, concat('{"code":', ji_jstr(x.job_category), ',"name":', ji_jstr(c.category_cn), ',"cnt":', CAST(x.job_cnt AS STRING),
                                        ',"pen":', CAST(x.pen AS STRING), '}') AS item
        FROM (SELECT skill_id, job_category, job_cnt, pen,
                     row_number() OVER (PARTITION BY skill_id ORDER BY job_cnt DESC, pen DESC, job_category) AS rn
              FROM jobinsight_dws.dws_group_skill_stat WHERE dt = '${hivevar:dt}' AND group_type = 'category') x
        JOIN (SELECT * FROM jobinsight_dim.dim_category WHERE dt = '${hivevar:dt}') c ON c.category_code = x.job_category
        WHERE x.rn <= 5) y
  GROUP BY skill_id) tc ON tc.skill_id = g.skill_id
LEFT JOIN (
  SELECT skill_id, concat('[', regexp_replace(concat_ws(',', sort_array(collect_list(concat(lpad(CAST(rn AS STRING), 3, '0'), '#', item)))),
                                             '(^|,)[0-9]{3}#', '$1'), ']') AS items
  FROM (SELECT skill_id, rn, concat('{"city":', ji_jstr(city), ',"cnt":', CAST(cnt AS STRING), '}') AS item
        FROM (SELECT k.skill_id, d.city, count(1) AS cnt, row_number() OVER (PARTITION BY k.skill_id ORDER BY count(1) DESC, d.city) AS rn
              FROM (SELECT job_id, skill_id FROM jobinsight_dwd.dwd_job_skill WHERE dt = '${hivevar:dt}' AND is_effective = 1) k
              JOIN (SELECT job_id, city FROM jobinsight_dwd.dwd_job_detail WHERE dt = '${hivevar:dt}' AND is_overseas = 0 AND province IS NOT NULL) d
                ON d.job_id = k.job_id
              GROUP BY k.skill_id, d.city) z
        WHERE rn <= 5) y
  GROUP BY skill_id) tcity ON tcity.skill_id = g.skill_id
LEFT JOIN (
  SELECT skill_id, concat('[', regexp_replace(concat_ws(',', sort_array(collect_list(concat(lpad(CAST(rn AS STRING), 3, '0'), '#', item)))),
                                             '(^|,)[0-9]{3}#', '$1'), ']') AS items
  FROM (SELECT skill_id, rn, concat('{"id":', ji_jstr(other_id), ',"name":', ji_jstr(other_name), ',"lift":', CAST(lift AS STRING),
                                    ',"pair":', CAST(pair_cnt AS STRING), '}') AS item
        FROM (SELECT e.*, row_number() OVER (PARTITION BY e.skill_id ORDER BY e.lift DESC, e.pair_cnt DESC, e.other_id) AS rn
              FROM (SELECT skill_a AS skill_id, skill_b AS other_id, b_name AS other_name, lift, pair_cnt
                    FROM jobinsight_ads.ads_skill_cooccur WHERE dt = '${hivevar:dt}' AND scope_category = 'ALL'
                    UNION ALL
                    SELECT skill_b, skill_a, a_name, lift, pair_cnt
                    FROM jobinsight_ads.ads_skill_cooccur WHERE dt = '${hivevar:dt}' AND scope_category = 'ALL') e) z
        WHERE rn <= 5) y
  GROUP BY skill_id) tco ON tco.skill_id = g.skill_id;
