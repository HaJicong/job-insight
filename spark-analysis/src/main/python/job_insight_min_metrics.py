#!/usr/bin/env python
"""Spark metrics and tabular exports for clean job JSONL data.

Input:
  hdfs:///job-insight/clean/v1/jobs_jsonl

Output:
  hdfs:///job-insight/analysis/v1/<metric_name>
  hdfs:///job-insight/analysis_tabular/v1/<metric_name>
  hdfs:///job-insight/clean_tabular/v1/clean_jobs
"""

import argparse

from pyspark.sql import SparkSession
from pyspark.sql import functions as F


EXPECTED_COLUMN_COUNT = 34
DATAX_NULL = r"\N"


def parse_args():
    parser = argparse.ArgumentParser(description="Generate minimal job insight metrics.")
    parser.add_argument(
        "--input",
        default="hdfs:///job-insight/clean/v1/jobs_jsonl",
        help="HDFS clean JSONL input directory.",
    )
    parser.add_argument(
        "--output",
        default="hdfs:///job-insight/analysis/v1",
        help="HDFS output root for analysis JSON directories.",
    )
    parser.add_argument(
        "--tabular-output",
        default="hdfs:///job-insight/analysis_tabular/v1",
        help="HDFS output root for analysis CSV directories.",
    )
    parser.add_argument(
        "--clean-tabular-output",
        default="hdfs:///job-insight/clean_tabular/v1",
        help="HDFS output root for clean detail tabular directories.",
    )
    parser.add_argument(
        "--mode",
        default="overwrite",
        choices=("overwrite", "error", "append", "ignore"),
        help="Spark write mode.",
    )
    parser.add_argument(
        "--top-skills",
        type=int,
        default=100,
        help="Maximum number of skills to keep in skill_frequency.",
    )
    parser.add_argument(
        "--min-cooccurrence",
        type=int,
        default=2,
        help="Minimum pair count kept in skill_cooccurrence.",
    )
    return parser.parse_args()


def clean_dim(col_name, fallback="unknown"):
    col = F.trim(F.col(col_name).cast("string"))
    return F.when(col.isNull() | (col == ""), F.lit(fallback)).otherwise(col)


def salary_metrics():
    return [
        F.count("*").alias("job_count"),
        F.count("salary_avg").alias("salary_record_count"),
        F.round(F.avg("salary_avg"), 2).alias("salary_avg_mean"),
        F.expr("percentile_approx(salary_avg, 0.5)").alias("salary_avg_median"),
        F.min("salary_avg").alias("salary_avg_min"),
        F.max("salary_avg").alias("salary_avg_max"),
    ]


def write_json(df, output_root, name, mode):
    path = output_root.rstrip("/") + "/" + name
    df.coalesce(1).write.mode(mode).json(path)
    print("Wrote metric:", name, "->", path)


def write_csv(df, output_root, name, mode):
    path = output_root.rstrip("/") + "/" + name
    df.coalesce(1).write.mode(mode).option("header", "true").csv(path)
    print("Wrote tabular metric:", name, "->", path)


def write_tsv(df, output_root, name, mode):
    path = output_root.rstrip("/") + "/" + name
    (
        df.coalesce(1)
        .write.mode(mode)
        .option("header", "true")
        .option("sep", "\t")
        .option("nullValue", DATAX_NULL)
        .option("emptyValue", DATAX_NULL)
        .csv(path)
    )
    print("Wrote tabular detail:", name, "->", path)


def safe_string_expr(expr):
    normalized = F.regexp_replace(F.coalesce(expr.cast("string"), F.lit("")), r"[\t\r\n]+", " ")
    normalized = F.regexp_replace(normalized, '"', "'")
    normalized = F.trim(normalized)
    return F.when(normalized == "", F.lit(DATAX_NULL)).otherwise(normalized)


def safe_text(col_name):
    return safe_string_expr(F.col(col_name))


def safe_number(col_name):
    return F.coalesce(F.col(col_name).cast("string"), F.lit(DATAX_NULL))


def safe_flag(col_name):
    return F.coalesce(F.col(col_name).cast("int"), F.lit(0)).cast("string")


def add_experience_bucket(df):
    exp_min = F.col("experience_min")
    exp_max = F.col("experience_max")
    fresh = F.col("is_fresh_graduate_friendly") == 1
    return df.withColumn(
        "experience_bucket",
        F.when(fresh, F.lit("fresh_or_intern"))
        .when(exp_min.isNull() & exp_max.isNull(), F.lit("unknown"))
        .when(exp_max.isNotNull() & (exp_max <= 1), F.lit("0-1"))
        .when(exp_min.isNotNull() & (exp_min < 3), F.lit("1-3"))
        .when(exp_min.isNotNull() & (exp_min < 5), F.lit("3-5"))
        .when(exp_min.isNotNull() & (exp_min >= 5), F.lit("5+"))
        .otherwise(F.lit("unknown")),
    )


def main():
    args = parse_args()
    spark = (
        SparkSession.builder.appName("job-insight-min-metrics")
        .config("spark.sql.session.timeZone", "Asia/Shanghai")
        .getOrCreate()
    )

    df = spark.read.json(args.input)
    df = df.cache()

    total_rows = df.count()
    column_count = len(df.columns)
    print("Input path:", args.input)
    print("Total rows:", total_rows)
    print("Column count:", column_count)

    if column_count != EXPECTED_COLUMN_COUNT:
        print(
            "WARN: expected",
            EXPECTED_COLUMN_COUNT,
            "columns, got",
            column_count,
        )

    normalized = (
        df.withColumn("job_category_norm", clean_dim("job_category"))
        .withColumn("city_norm", clean_dim("city"))
        .withColumn("province_norm", clean_dim("province"))
        .withColumn("education_level_norm", clean_dim("education_level"))
        .withColumn("source_norm", clean_dim("source"))
    )
    normalized = add_experience_bucket(normalized)
    skill_rows = (
        normalized.select("job_id", F.explode_outer("skills").alias("skill"))
        .withColumn("skill", F.trim(F.col("skill").cast("string")))
        .where(F.col("skill").isNotNull() & (F.col("skill") != ""))
    )

    run_summary = (
        normalized.agg(
            F.count("*").alias("total_rows"),
            F.countDistinct("job_id").alias("distinct_job_ids"),
            F.count("salary_avg").alias("salary_record_count"),
            F.sum(F.when(F.col("is_ai_related") == 1, 1).otherwise(0)).alias("ai_related_count"),
            F.sum(F.when(F.col("is_llm_related") == 1, 1).otherwise(0)).alias("llm_related_count"),
            F.sum(F.when(F.col("is_fresh_graduate_friendly") == 1, 1).otherwise(0)).alias(
                "fresh_graduate_friendly_count"
            ),
        )
        .withColumn("column_count", F.lit(column_count))
        .withColumn("input_path", F.lit(args.input))
        .withColumn("output_path", F.lit(args.output))
    )

    job_category_summary = (
        normalized.groupBy(F.col("job_category_norm").alias("job_category"))
        .agg(
            *salary_metrics(),
            F.sum(F.when(F.col("is_ai_related") == 1, 1).otherwise(0)).alias("ai_related_count"),
            F.sum(F.when(F.col("is_llm_related") == 1, 1).otherwise(0)).alias("llm_related_count"),
            F.sum(F.when(F.col("is_fresh_graduate_friendly") == 1, 1).otherwise(0)).alias(
                "fresh_graduate_friendly_count"
            ),
        )
        .orderBy(F.desc("job_count"), F.asc("job_category"))
    )

    city_salary_summary = (
        normalized.groupBy(
            F.col("province_norm").alias("province"),
            F.col("city_norm").alias("city"),
        )
        .agg(*salary_metrics())
        .orderBy(F.desc("job_count"), F.asc("province"), F.asc("city"))
    )

    education_summary = (
        normalized.groupBy(F.col("education_level_norm").alias("education_level"))
        .agg(*salary_metrics())
        .orderBy(F.desc("job_count"), F.asc("education_level"))
    )

    experience_summary = (
        normalized.groupBy("experience_bucket")
        .agg(*salary_metrics())
        .orderBy(F.asc("experience_bucket"))
    )

    source_summary = (
        normalized.groupBy(F.col("source_norm").alias("source"))
        .agg(*salary_metrics())
        .orderBy(F.desc("job_count"), F.asc("source"))
    )

    skill_frequency = (
        skill_rows.groupBy("skill")
        .agg(F.count("*").alias("skill_count"))
        .orderBy(F.desc("skill_count"), F.asc("skill"))
        .limit(args.top_skills)
    )

    data_quality_base = normalized.agg(
        F.count("*").alias("total_rows"),
        F.countDistinct("job_id").alias("distinct_job_ids"),
        (F.count("*") - F.countDistinct("job_id")).alias("duplicate_count"),
        F.count("salary_avg").alias("salary_record_count"),
        F.sum(F.when(F.col("city").isNull() | (F.trim(F.col("city")) == ""), 1).otherwise(0)).alias(
            "city_missing_count"
        ),
        F.sum(
            F.when(F.col("education_level").isNull() | (F.trim(F.col("education_level")) == ""), 1).otherwise(0)
        ).alias("education_missing_count"),
        F.sum(
            F.when(
                (F.col("experience_text").isNull() | (F.trim(F.col("experience_text")) == ""))
                & F.col("experience_min").isNull()
                & F.col("experience_max").isNull(),
                1,
            ).otherwise(0)
        ).alias("experience_missing_count"),
        F.sum(F.when(F.col("skills").isNull() | (F.size(F.col("skills")) == 0), 1).otherwise(0)).alias(
            "skills_empty_count"
        ),
        F.sum(F.when(F.col("is_ai_related") == 1, 1).otherwise(0)).alias("ai_related_count"),
        F.sum(F.when(F.col("is_llm_related") == 1, 1).otherwise(0)).alias("llm_related_count"),
    )
    data_quality_summary = data_quality_base.selectExpr(
        """
        stack(
          10,
          'total_rows', cast(total_rows as double), cast(total_rows as string),
          'distinct_job_ids', cast(distinct_job_ids as double), cast(distinct_job_ids as string),
          'duplicate_count', cast(duplicate_count as double), cast(duplicate_count as string),
          'salary_parse_success_rate',
            case when total_rows = 0 then 0.0 else round(salary_record_count / total_rows, 6) end,
            concat(cast(salary_record_count as string), '/', cast(total_rows as string)),
          'city_missing_count', cast(city_missing_count as double), cast(city_missing_count as string),
          'education_missing_count', cast(education_missing_count as double), cast(education_missing_count as string),
          'experience_missing_count', cast(experience_missing_count as double), cast(experience_missing_count as string),
          'skills_empty_count', cast(skills_empty_count as double), cast(skills_empty_count as string),
          'ai_related_count', cast(ai_related_count as double), cast(ai_related_count as string),
          'llm_related_count', cast(llm_related_count as double), cast(llm_related_count as string)
        ) as (metric_name, metric_value, metric_text)
        """
    )

    salary_bucketed = normalized.withColumn(
        "salary_bucket",
        F.when(F.col("salary_avg").isNull(), F.lit("unknown"))
        .when(F.col("salary_avg") < 10000, F.lit("0-10k"))
        .when(F.col("salary_avg") < 20000, F.lit("10-20k"))
        .when(F.col("salary_avg") < 30000, F.lit("20-30k"))
        .when(F.col("salary_avg") < 50000, F.lit("30-50k"))
        .otherwise(F.lit("50k+")),
    ).withColumn(
        "salary_bucket_order",
        F.when(F.col("salary_bucket") == "0-10k", 1)
        .when(F.col("salary_bucket") == "10-20k", 2)
        .when(F.col("salary_bucket") == "20-30k", 3)
        .when(F.col("salary_bucket") == "30-50k", 4)
        .when(F.col("salary_bucket") == "50k+", 5)
        .otherwise(99),
    )
    salary_distribution = (
        salary_bucketed.groupBy("salary_bucket", "salary_bucket_order")
        .agg(
            F.count("*").alias("job_count"),
            F.sum(F.when(F.col("is_ai_related") == 1, 1).otherwise(0)).alias("ai_related_count"),
            F.sum(F.when(F.col("is_llm_related") == 1, 1).otherwise(0)).alias("llm_related_count"),
            F.sum(F.when(F.col("is_fresh_graduate_friendly") == 1, 1).otherwise(0)).alias(
                "fresh_graduate_friendly_count"
            ),
        )
        .orderBy("salary_bucket_order")
        .withColumnRenamed("salary_bucket_order", "bucket_order")
    )

    city_category_matrix = (
        normalized.groupBy(
            F.col("province_norm").alias("province"),
            F.col("city_norm").alias("city"),
            F.col("job_category_norm").alias("job_category"),
        )
        .agg(
            F.count("*").alias("job_count"),
            F.count("salary_avg").alias("salary_record_count"),
            F.round(F.avg("salary_avg"), 2).alias("salary_avg_mean"),
            F.expr("percentile_approx(salary_avg, 0.5)").alias("salary_avg_median"),
            F.sum(F.when(F.col("is_ai_related") == 1, 1).otherwise(0)).alias("ai_related_count"),
            F.sum(F.when(F.col("is_llm_related") == 1, 1).otherwise(0)).alias("llm_related_count"),
            F.sum(F.when(F.col("is_fresh_graduate_friendly") == 1, 1).otherwise(0)).alias(
                "fresh_graduate_friendly_count"
            ),
        )
        .orderBy(F.desc("job_count"), F.asc("province"), F.asc("city"), F.asc("job_category"))
    )

    skills_per_job = (
        skill_rows.groupBy("job_id")
        .agg(F.sort_array(F.collect_set("skill")).alias("skills_unique"))
        .where(F.size(F.col("skills_unique")) >= 2)
    )
    skill_left = skills_per_job.select("job_id", F.posexplode("skills_unique").alias("pos_a", "skill_a"))
    skill_right = skills_per_job.select("job_id", F.posexplode("skills_unique").alias("pos_b", "skill_b"))
    skill_cooccurrence = (
        skill_left.join(skill_right, "job_id")
        .where(F.col("pos_a") < F.col("pos_b"))
        .groupBy("skill_a", "skill_b")
        .agg(F.count("*").alias("pair_count"))
        .where(F.col("pair_count") >= args.min_cooccurrence)
        .orderBy(F.desc("pair_count"), F.asc("skill_a"), F.asc("skill_b"))
    )

    clean_jobs_tabular = normalized.select(
        safe_text("job_id").alias("job_id"),
        safe_text("source").alias("source"),
        safe_text("source_dataset").alias("source_dataset"),
        safe_text("source_job_id").alias("source_job_id"),
        safe_text("job_url").alias("job_url"),
        safe_text("job_title").alias("job_title"),
        safe_text("job_category").alias("job_category"),
        safe_text("company_name").alias("company_name"),
        safe_text("city").alias("city"),
        safe_text("district").alias("district"),
        safe_text("province").alias("province"),
        safe_text("country").alias("country"),
        safe_text("salary_text").alias("salary_text"),
        safe_number("salary_min").alias("salary_min"),
        safe_number("salary_max").alias("salary_max"),
        safe_number("salary_avg").alias("salary_avg"),
        safe_text("salary_unit").alias("salary_unit"),
        safe_text("experience_text").alias("experience_text"),
        safe_number("experience_min").alias("experience_min"),
        safe_number("experience_max").alias("experience_max"),
        safe_text("education_text").alias("education_text"),
        safe_text("education_level").alias("education_level"),
        safe_text("company_size").alias("company_size"),
        safe_text("industry").alias("industry"),
        safe_string_expr(F.concat_ws(";", F.col("skills"))).alias("skills"),
        safe_flag("is_tech_related").alias("is_tech_related"),
        safe_flag("is_ai_related").alias("is_ai_related"),
        safe_flag("is_llm_related").alias("is_llm_related"),
        safe_flag("is_fresh_graduate_friendly").alias("is_fresh_graduate_friendly"),
        safe_text("posted_date").alias("posted_date"),
        safe_text("crawl_date").alias("crawl_date"),
        safe_text("description_cleaned").alias("description_cleaned"),
        safe_text("responsibility_text").alias("responsibility_text"),
        safe_text("requirement_text").alias("requirement_text"),
    )

    write_json(run_summary, args.output, "run_summary", args.mode)
    write_json(job_category_summary, args.output, "job_category_summary", args.mode)
    write_json(city_salary_summary, args.output, "city_salary_summary", args.mode)
    write_json(education_summary, args.output, "education_summary", args.mode)
    write_json(experience_summary, args.output, "experience_summary", args.mode)
    write_json(source_summary, args.output, "source_summary", args.mode)
    write_json(skill_frequency, args.output, "skill_frequency", args.mode)
    write_json(data_quality_summary, args.output, "data_quality_summary", args.mode)
    write_json(salary_distribution, args.output, "salary_distribution", args.mode)
    write_json(city_category_matrix, args.output, "city_category_matrix", args.mode)
    write_json(skill_cooccurrence, args.output, "skill_cooccurrence", args.mode)

    tabular_run_summary = run_summary.select(
        "total_rows",
        "distinct_job_ids",
        "salary_record_count",
        "ai_related_count",
        "llm_related_count",
        "fresh_graduate_friendly_count",
        "column_count",
        "input_path",
        "output_path",
    )
    tabular_job_category_summary = job_category_summary.select(
        "job_category",
        "job_count",
        "salary_record_count",
        "salary_avg_mean",
        "salary_avg_median",
        "salary_avg_min",
        "salary_avg_max",
        "ai_related_count",
        "llm_related_count",
        "fresh_graduate_friendly_count",
    )

    write_csv(tabular_run_summary, args.tabular_output, "run_summary", args.mode)
    write_csv(tabular_job_category_summary, args.tabular_output, "job_category_summary", args.mode)
    write_csv(city_salary_summary, args.tabular_output, "city_salary_summary", args.mode)
    write_csv(education_summary, args.tabular_output, "education_summary", args.mode)
    write_csv(experience_summary, args.tabular_output, "experience_summary", args.mode)
    write_csv(source_summary, args.tabular_output, "source_summary", args.mode)
    write_csv(skill_frequency, args.tabular_output, "skill_frequency", args.mode)
    write_csv(data_quality_summary, args.tabular_output, "data_quality_summary", args.mode)
    write_csv(salary_distribution, args.tabular_output, "salary_distribution", args.mode)
    write_csv(city_category_matrix, args.tabular_output, "city_category_matrix", args.mode)
    write_csv(skill_cooccurrence, args.tabular_output, "skill_cooccurrence", args.mode)
    write_tsv(clean_jobs_tabular, args.clean_tabular_output, "clean_jobs", args.mode)

    df.unpersist()
    spark.stop()


if __name__ == "__main__":
    main()
