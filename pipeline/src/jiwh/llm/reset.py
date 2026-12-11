"""LLM_ENABLED=0 时由 llm_stage.sh extract 调用：把上一批的大模型输出清成空文件，下游只用规则 R0 与规则类别。"""

from jiwh.whio import write_jsonl

if __name__ == "__main__":
    for rel in ("stg/stg_skill_mention/llm.jsonl", "stg/stg_llm_category/part-00000.jsonl",
                "stg/stg_skill_suggest/part-00000.jsonl"):
        write_jsonl(rel, [])
    print("llm outputs cleared")
