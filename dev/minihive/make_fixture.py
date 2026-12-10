"""Agent 侧验证用：把旧仓库 data/sample/jobs_sample_balanced_600.jsonl 转为 ODS 原始 25 字段的 JSON Lines。

样本已带 RAW 全部字段，这里只做「全部转字符串」与字段裁剪；不添加任何个人信息。
用法：python make_fixture.py <sample.jsonl> <out.jsonl>
"""
import json
import sys

FIELDS = ("source source_job_id job_url title company_name city district location_text company_url company_size "
          "industry_name salary_text experience_text education_text responsibility_text requirement_text "
          "description_text posted_at_raw posted_at_date tags skill_tags welfare_tags is_active crawled_at content_hash").split()

src, dst = sys.argv[1], sys.argv[2]
n = 0
with open(src, encoding="utf-8") as f, open(dst, "w", encoding="utf-8") as out:
    for line in f:
        rec = json.loads(line)
        row = {k: ("" if rec.get(k) is None else str(rec.get(k))) for k in FIELDS}
        out.write(json.dumps(row, ensure_ascii=False) + "\n")
        n += 1
print("fixture rows", n)
