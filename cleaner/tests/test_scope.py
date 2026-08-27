from jobclean.cleaners.scope import in_scope


def test_tech_family_auto_includes():
    assert in_scope(job_family="技术", title="土建工程师", description="...") == 1


def test_keyword_in_title():
    assert in_scope(job_family="产品", title="AI产品经理", description="") == 1


def test_keyword_in_description():
    assert (
        in_scope(
            job_family="产品",
            title="高级产品经理",
            description="负责知识图谱和大模型方向的产品规划",
        )
        == 1
    )


def test_non_tech_no_keyword():
    assert in_scope(job_family="设计", title="平面设计师", description="海报制作") == 0
    assert in_scope(job_family="", title="", description="") == 0


def test_prefiltered_source_always_in_scope():
    # Zhilian is crawled by IT category, so even a record whose title/description
    # carries none of the keyword vocabulary (and has no job_family) is in scope.
    assert (
        in_scope(
            job_family="",
            title=".NET软件工程师",
            description="负责企业管理系统开发与维护",
            source="zhilian",
        )
        == 1
    )
    # A non-tech-looking zhilian title still passes: the upstream crawler
    # already guaranteed scope; we do not second-guess it with a keyword filter.
    assert in_scope(job_family="", title="ABAP开发工程师", description="", source="zhilian") == 1


def test_source_is_case_insensitive():
    assert in_scope(job_family="", title="x", description="", source="ZhiLian") == 1


def test_unknown_source_falls_back_to_keyword_filter():
    # An unrecognized source gets the Tencent-style filter, not a free pass.
    assert in_scope(job_family="", title="行政专员", description="前台接待", source="boss") == 0


def test_short_latin_keyword_does_not_match_substring():
    # "Sai" must not trigger the AI keyword.
    assert (
        in_scope(
            job_family="设计",
            title="2D角原画设计",
            description="熟练掌握Photoshop/Sai等绘画工具",
        )
        == 0
    )


def test_short_latin_keyword_matches_with_boundary():
    assert (
        in_scope(
            job_family="产品",
            title="AI 产品经理",
            description="负责 AI 方向产品规划",
        )
        == 1
    )
