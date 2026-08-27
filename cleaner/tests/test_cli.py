import json
from pathlib import Path

from jobclean.cli import main


def _sample_records() -> list[dict]:
    return [
        {
            "source": "tencent",
            "source_job_id": "abc",
            "job_url": "u",
            "title": "#数据-数据科学家#",
            "company_name": "Tencent",
            "city": "深圳",
            "location_text": "深圳",
            "salary_text": "",
            "experience_text": "三年以上工作经验",
            "education_text": "",
            "description_text": "1. 大数据分析\n\n1. 本科以上",
            "posted_at_raw": "2026年05月22日",
            "posted_at_date": "2026-05-22",
            "tags": "IEG;技术;数据中台",
            "is_active": "true",
            "crawled_at": "2026-05-23T08:00:56Z",
            "content_hash": "h1",
        },
        {
            "source": "tencent",
            "source_job_id": "def",
            "job_url": "u",
            "title": "平面设计师",
            "company_name": "Tencent",
            "city": "上海",
            "location_text": "上海",
            "salary_text": "",
            "experience_text": "不限",
            "education_text": "",
            "description_text": "海报制作",
            "posted_at_raw": "",
            "posted_at_date": "2026-05-10",
            "tags": "IEG;设计;海外发行",
            "is_active": "true",
            "crawled_at": "2026-05-23T08:00:56Z",
            "content_hash": "h2",
        },
    ]


def test_clean_command_writes_outputs(tmp_path: Path):
    in_path = tmp_path / "input.json"
    in_path.write_text(json.dumps(_sample_records(), ensure_ascii=False), encoding="utf-8")
    out_path = tmp_path / "out.json"
    in_scope_path = tmp_path / "in_scope.json"
    report_path = tmp_path / "report.json"

    rc = main(
        [
            "clean",
            "--input",
            str(in_path),
            "--output",
            str(out_path),
            "--in-scope-output",
            str(in_scope_path),
            "--report",
            str(report_path),
        ]
    )
    assert rc == 0

    cleaned = json.loads(out_path.read_text(encoding="utf-8"))
    assert len(cleaned) == 2
    assert all("title_normalized" in row for row in cleaned)

    in_scope = json.loads(in_scope_path.read_text(encoding="utf-8"))
    assert len(in_scope) == 1
    assert in_scope[0]["job_family"] == "技术"

    report = json.loads(report_path.read_text(encoding="utf-8"))
    assert report["total_records"] == 2
    assert report["in_scope_records"] == 1
    # top_cities counts only in-scope China rows; the one in-scope job is 深圳.
    assert report["top_cities"] == [["深圳", 1]]


def test_clean_command_writes_ai_ready(tmp_path: Path):
    in_path = tmp_path / "input.json"
    in_path.write_text(json.dumps(_sample_records(), ensure_ascii=False), encoding="utf-8")
    out_path = tmp_path / "out.json"
    ai_ready_path = tmp_path / "ai_ready.json"

    rc = main(
        [
            "clean",
            "--input",
            str(in_path),
            "--output",
            str(out_path),
            "--ai-ready-output",
            str(ai_ready_path),
        ]
    )
    assert rc == 0

    ai_ready = json.loads(ai_ready_path.read_text(encoding="utf-8"))
    # Only the in-scope (tech) record is projected.
    assert len(ai_ready) == 1
    rec = ai_ready[0]
    assert rec["job_id"] == "tencent:abc"
    assert rec["source"] == "tencent"
    # Tencent lacks salary/education columns -> null in the uniform schema.
    assert rec["salary_month"] is None
    assert rec["education"] is None
    assert "skill_candidates" in rec


def test_clean_command_writes_clean_schema_jsonl(tmp_path: Path):
    in_path = tmp_path / "input.json"
    in_path.write_text(json.dumps(_sample_records(), ensure_ascii=False), encoding="utf-8")
    out_path = tmp_path / "out.json"
    clean_schema_path = tmp_path / "clean.jsonl"

    rc = main(
        [
            "clean",
            "--input",
            str(in_path),
            "--output",
            str(out_path),
            "--clean-schema-output",
            str(clean_schema_path),
        ]
    )
    assert rc == 0

    lines = clean_schema_path.read_text(encoding="utf-8").splitlines()
    assert len(lines) == 2
    rec = json.loads(lines[0])
    assert rec["job_id"] == "tencent:abc"
    assert rec["job_title"] == "数据-数据科学家"
    assert rec["salary_min"] is None
    assert "job_category" in rec


def test_clean_command_use_llm_invokes_factory(tmp_path: Path, monkeypatch):
    """--use-llm wires a client into the pipeline without needing live creds."""
    in_path = tmp_path / "input.json"
    in_path.write_text(json.dumps(_sample_records(), ensure_ascii=False), encoding="utf-8")
    out_path = tmp_path / "out.json"

    calls = {"n": 0}

    class _FakeClient:
        def chat(self, messages):  # pragma: no cover - not reached on these samples
            return '{"responsibility": "x", "requirement": "y"}'

    def _fake_get_client(config=None):
        calls["n"] += 1
        return _FakeClient()

    # The CLI imports get_client lazily from jobclean.llm inside handle_clean,
    # and checks the resolved config has a non-empty api_key first.
    monkeypatch.setenv("MIMO_API_KEY", "tp-test-key")
    monkeypatch.setattr("jobclean.llm.get_client", _fake_get_client)

    rc = main(["clean", "--input", str(in_path), "--output", str(out_path), "--use-llm"])
    assert rc == 0
    assert calls["n"] == 1  # the factory was consulted exactly once


def test_clean_use_llm_without_key_fails_fast(tmp_path: Path, monkeypatch):
    """--use-llm with an empty MIMO_API_KEY must error, not silently degrade."""
    in_path = tmp_path / "input.json"
    in_path.write_text(json.dumps(_sample_records(), ensure_ascii=False), encoding="utf-8")
    out_path = tmp_path / "out.json"

    monkeypatch.delenv("MIMO_API_KEY", raising=False)

    # main() catches RuntimeError and returns exit code 2.
    rc = main(["clean", "--input", str(in_path), "--output", str(out_path), "--use-llm"])
    assert rc == 2
    # The cleaned output should NOT have been written on a fail-fast.
    assert not out_path.exists()
