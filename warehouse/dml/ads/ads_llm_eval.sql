-- jobinsight_llm_eval Flow：jiwh.llm.eval 输出（stg_llm_eval）→ ads_llm_eval 当批分区
INSERT OVERWRITE TABLE jobinsight_ads.ads_llm_eval PARTITION (dt = '${hivevar:dt}')
SELECT run_id, system, model, prompt_version, split, n_jobs, precision_micro, recall_micro, f1, f1_ci_low, f1_ci_high, macro_f1,
       coverage, halluc_rate, json_valid, level_acc, self_consistency, latency_p50, latency_p95, cost_per_1k, composite_score, category_acc, created_at
FROM jobinsight_stg.stg_llm_eval;
