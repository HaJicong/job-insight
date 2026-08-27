#!/usr/bin/env python3
"""Generate DataX jobs for Spark clean detail and analysis outputs.

No passwords are written to source control by default. Pass the password with
MYSQL_PASSWORD in the VM shell before running this generator.
"""

import argparse
import json
import os
from pathlib import Path


METRICS = {
    "clean_jobs": {
        "table": "clean_jobs",
        "hdfs_root_arg": "clean_hdfs_root",
        "field_delimiter": "\t",
        "columns": [
            "job_id",
            "source",
            "source_dataset",
            "source_job_id",
            "job_url",
            "job_title",
            "job_category",
            "company_name",
            "city",
            "district",
            "province",
            "country",
            "salary_text",
            "salary_min",
            "salary_max",
            "salary_avg",
            "salary_unit",
            "experience_text",
            "experience_min",
            "experience_max",
            "education_text",
            "education_level",
            "company_size",
            "industry",
            "skills",
            "is_tech_related",
            "is_ai_related",
            "is_llm_related",
            "is_fresh_graduate_friendly",
            "posted_date",
            "crawl_date",
            "description_cleaned",
            "responsibility_text",
            "requirement_text",
        ],
    },
    "run_summary": {
        "table": "analysis_run_summary",
        "columns": [
            "total_rows",
            "distinct_job_ids",
            "salary_record_count",
            "ai_related_count",
            "llm_related_count",
            "fresh_graduate_friendly_count",
            "column_count",
            "input_path",
            "output_path",
        ],
    },
    "job_category_summary": {
        "table": "analysis_job_category_summary",
        "columns": [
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
        ],
    },
    "city_salary_summary": {
        "table": "analysis_city_salary_summary",
        "columns": [
            "province",
            "city",
            "job_count",
            "salary_record_count",
            "salary_avg_mean",
            "salary_avg_median",
            "salary_avg_min",
            "salary_avg_max",
        ],
    },
    "education_summary": {
        "table": "analysis_education_summary",
        "columns": [
            "education_level",
            "job_count",
            "salary_record_count",
            "salary_avg_mean",
            "salary_avg_median",
            "salary_avg_min",
            "salary_avg_max",
        ],
    },
    "experience_summary": {
        "table": "analysis_experience_summary",
        "columns": [
            "experience_bucket",
            "job_count",
            "salary_record_count",
            "salary_avg_mean",
            "salary_avg_median",
            "salary_avg_min",
            "salary_avg_max",
        ],
    },
    "source_summary": {
        "table": "analysis_source_summary",
        "columns": [
            "source",
            "job_count",
            "salary_record_count",
            "salary_avg_mean",
            "salary_avg_median",
            "salary_avg_min",
            "salary_avg_max",
        ],
    },
    "skill_frequency": {
        "table": "analysis_skill_frequency",
        "columns": ["skill", "skill_count"],
    },
    "data_quality_summary": {
        "table": "analysis_data_quality_summary",
        "columns": ["metric_name", "metric_value", "metric_text"],
    },
    "salary_distribution": {
        "table": "analysis_salary_distribution",
        "columns": [
            "salary_bucket",
            "bucket_order",
            "job_count",
            "ai_related_count",
            "llm_related_count",
            "fresh_graduate_friendly_count",
        ],
    },
    "city_category_matrix": {
        "table": "analysis_city_category_matrix",
        "columns": [
            "province",
            "city",
            "job_category",
            "job_count",
            "salary_record_count",
            "salary_avg_mean",
            "salary_avg_median",
            "ai_related_count",
            "llm_related_count",
            "fresh_graduate_friendly_count",
        ],
    },
    "skill_cooccurrence": {
        "table": "analysis_skill_cooccurrence",
        "columns": ["skill_a", "skill_b", "pair_count"],
    },
}


def parse_args():
    parser = argparse.ArgumentParser(description="Generate DataX analysis jobs.")
    parser.add_argument("--output-dir", default="runtime/datax/jobs/analysis_v1")
    parser.add_argument("--hdfs-default-fs", default="hdfs://master:9000")
    parser.add_argument("--hdfs-root", default="/job-insight/analysis_tabular/v1")
    parser.add_argument("--clean-hdfs-root", default="/job-insight/clean_tabular/v1")
    parser.add_argument("--mysql-host", default="127.0.0.1")
    parser.add_argument("--mysql-port", default="3306")
    parser.add_argument("--mysql-db", default="job_insight")
    parser.add_argument("--mysql-user", default="root")
    parser.add_argument("--mysql-password", default=os.environ.get("MYSQL_PASSWORD", "__MYSQL_PASSWORD_FROM_ENV__"))
    return parser.parse_args()


def build_job(metric_name, metric, args):
    table = metric["table"]
    columns = metric["columns"]
    hdfs_root = getattr(args, metric.get("hdfs_root_arg", "hdfs_root"))
    field_delimiter = metric.get("field_delimiter", ",")
    return {
        "job": {
            "setting": {
                "speed": {"channel": 1},
                "errorLimit": {"record": 0, "percentage": 0.02},
            },
            "content": [
                {
                    "reader": {
                        "name": "hdfsreader",
                        "parameter": {
                            "defaultFS": args.hdfs_default_fs,
                            "path": f"{hdfs_root}/{metric_name}/part-*",
                            "fileType": "csv",
                            "encoding": "UTF-8",
                            "fieldDelimiter": field_delimiter,
                            "skipHeader": True,
                            "nullFormat": "\\N",
                            "column": [{"index": idx, "type": "string"} for idx, _ in enumerate(columns)],
                        },
                    },
                    "writer": {
                        "name": "mysqlwriter",
                        "parameter": {
                            "username": args.mysql_user,
                            "password": args.mysql_password,
                            "column": columns,
                            "preSql": [f"TRUNCATE TABLE {table}"],
                            "connection": [
                                {
                                    "jdbcUrl": f"jdbc:mysql://{args.mysql_host}:{args.mysql_port}/{args.mysql_db}?useUnicode=true&characterEncoding=utf8&useSSL=false",
                                    "table": [table],
                                }
                            ],
                        },
                    },
                }
            ],
        }
    }


def main():
    args = parse_args()
    output_dir = Path(args.output_dir)
    output_dir.mkdir(parents=True, exist_ok=True)

    for metric_name, metric in METRICS.items():
        job = build_job(metric_name, metric, args)
        target = output_dir / f"{metric_name}.json"
        target.write_text(json.dumps(job, ensure_ascii=False, indent=2), encoding="utf-8")
        print(target)

    if args.mysql_password == "__MYSQL_PASSWORD_FROM_ENV__":
        print("WARN: MYSQL_PASSWORD was not set; generated jobs contain __MYSQL_PASSWORD_FROM_ENV__.")


if __name__ == "__main__":
    main()
