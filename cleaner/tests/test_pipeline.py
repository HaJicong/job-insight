from jobclean.pipeline import clean_record

SAMPLE_RAW = {
    "source": "tencent",
    "source_job_id": "abc123",
    "job_url": "http://careers.tencent.com/jobdesc.html?postId=abc123",
    "title": "#QQ游戏中心-发行运营#",
    "company_name": "Tencent",
    "city": "深圳",
    "location_text": "深圳",
    "salary_text": "",
    "experience_text": "三年以上工作经验",
    "education_text": "",
    "description_text": "1. 负责发行运营\n2. 渠道分发\n\n1. 本科以上\n2. 良好沟通能力",
    "posted_at_raw": "2026年05月22日",
    "posted_at_date": "2026-05-22",
    "tags": "IEG;产品;QQ游戏",
    "is_active": "true",
    "crawled_at": "2026-05-23T08:00:56Z",
    "content_hash": "deadbeef",
}


def test_pipeline_enriches_all_new_fields():
    out = clean_record(SAMPLE_RAW)
    # original 17 fields preserved
    assert out["source_job_id"] == "abc123"
    assert out["title"] == "#QQ游戏中心-发行运营#"
    # new fields
    assert out["title_normalized"] == "QQ游戏中心-发行运营"
    assert out["country"] == "中国"
    assert out["is_domestic"] == 1
    assert out["exp_min_years"] == 3
    assert out["exp_max_years"] == ""
    assert out["org_unit"] == "IEG"
    assert out["job_family"] == "产品"
    assert out["product"] == "QQ游戏"
    assert out["desc_responsibility"]
    assert out["desc_requirement"]
    # not in tech and no keyword -> out of scope
    assert out["in_scope"] == 0


def test_pipeline_marks_tech_family_in_scope():
    raw = dict(SAMPLE_RAW, tags="IEG;技术;HI-端游-海外版")
    out = clean_record(raw)
    assert out["in_scope"] == 1


def test_pipeline_handles_empty_record():
    out = clean_record({"source": "tencent"})
    assert out["title_normalized"] == ""
    assert out["country"] == "未知"
    assert out["exp_min_years"] == ""


def test_pipeline_passes_through_23col_fields():
    raw = dict(
        SAMPLE_RAW,
        district="南山区",
        company_url="https://www.zhaopin.com/co",
        company_size="500-999人",
        industry_name="互联网",
        skill_tags=["Python", "SQL"],
        welfare_tags=["五险一金"],
    )
    out = clean_record(raw)
    assert out["district"] == "南山区"
    assert out["company_url"] == "https://www.zhaopin.com/co"
    assert out["company_size"] == "500-999人"
    assert out["industry_name"] == "互联网"
    # list-valued tag fields are normalized to ";"-joined strings
    assert out["skill_tags"] == "Python;SQL"
    assert out["welfare_tags"] == "五险一金"


def test_pipeline_adds_city_and_province():
    out = clean_record(dict(SAMPLE_RAW, city="深圳·南山区"))
    assert out["city_normalized"] == "深圳"
    assert out["province"] == "广东"
    assert out["district"] == "南山区"
    assert out["is_china"] == 1


def test_pipeline_old_export_missing_new_cols():
    # A 17-column legacy export (no district/company_* keys) must still load
    # and produce empty passthrough fields rather than KeyError.
    legacy = {k: SAMPLE_RAW[k] for k in ("source", "title", "city", "tags")}
    out = clean_record(legacy)
    assert out["district"] == ""
    assert out["skill_tags"] == ""


# --- new wave-3 fields: salary / education / skills / segmentation ----------
ZHILIAN_RAW = {
    "source": "zhilian",
    "source_job_id": "z1",
    "title": "Python后端工程师",
    "city": "上海·静安",
    "salary_text": "4-6万",
    "experience_text": "5-10年",
    "education_text": "本科",
    "skill_tags": "Python;MySQL",
    "tags": "技术;后端",
    "description_text": (
        "岗位职责\n负责后端开发\n任职要求\n本科以上,熟悉 Python 和 MySQL,三年经验优先"
    ),
    "posted_at_date": "2026-04-09",
    "content_hash": "z-hash",
}


def test_pipeline_parses_salary_education():
    out = clean_record(ZHILIAN_RAW)
    assert out["salary_min_month"] == 40000
    assert out["salary_max_month"] == 60000
    assert out["education_level"] == "本科"


def test_pipeline_extracts_skills_from_requirement_and_tags():
    out = clean_record(ZHILIAN_RAW)
    assert "Python" in out["skill_candidates"]
    assert "MySQL" in out["skill_candidates"]
    # skill_sources carries provenance dicts
    assert all("source" in s for s in out["skill_sources"])


def test_pipeline_records_segmentation_provenance():
    out = clean_record(ZHILIAN_RAW)
    # pure-rule path (no llm_client) -> method "rule", confidence present
    assert out["seg_method"] == "rule"
    assert isinstance(out["seg_confidence"], float)


def test_pipeline_empty_salary_education_for_tencent():
    out = clean_record(SAMPLE_RAW)
    assert out["salary_min_month"] == ""
    assert out["education_level"] == ""


def test_pipeline_uses_responsibility_requirement_when_description_missing():
    raw = dict(
        ZHILIAN_RAW,
        description_text="",
        responsibility_text="负责大模型应用开发",
        requirement_text="熟悉 Python 和 PyTorch",
    )
    out = clean_record(raw)
    assert "负责大模型应用开发" in out["desc_responsibility"]
    assert "Python" in out["desc_requirement"]
