from jobclean.cleaners.skills import extract_skills


def test_chinese_substring_match():
    # CJK terms match as plain substrings (no word boundaries in Chinese).
    out = extract_skills(requirement="负责机器学习模型训练", skill_tags="")
    skills = {d["skill"] for d in out}
    assert "机器学习" in skills
    assert all(d["source"] == "requirement" for d in out)


def test_latin_word_boundary_matches_real_token():
    # "Java工程师" should still surface Java (Chinese chars are boundaries).
    out = extract_skills(requirement="资深Java工程师", skill_tags="")
    assert {"skill": "Java", "source": "requirement"} in out


def test_latin_boundary_blocks_substring_false_positive():
    # "available"/"certification" contain "ai"/"c" but must NOT trigger AI / C.
    out = extract_skills(
        requirement="must be available with relevant certification", skill_tags=""
    )
    assert out == []


def test_go_does_not_match_inside_google():
    out = extract_skills(requirement="search on Google every day", skill_tags="")
    assert out == []


def test_dual_source_dedup_prefers_requirement():
    # Java in both sources -> reported once, tagged as requirement.
    out = extract_skills(requirement="精通 Java 开发", skill_tags="Java;Spring")
    java = [d for d in out if d["skill"] == "Java"]
    assert java == [{"skill": "Java", "source": "requirement"}]
    # Spring only in tags -> source "tag".
    spring = [d for d in out if d["skill"] == "Spring"]
    assert spring == [{"skill": "Spring", "source": "tag"}]


def test_tag_only_source_label():
    out = extract_skills(requirement="普通文员岗位", skill_tags="Python;MySQL")
    by_skill = {d["skill"]: d["source"] for d in out}
    assert by_skill.get("Python") == "tag"
    assert by_skill.get("MySQL") == "tag"


def test_longest_match_wins_for_c_family():
    # Bare "C" must not fire inside "C++" / "C#".
    out = extract_skills(requirement="熟悉 C++ 编程", skill_tags="")
    skills = {d["skill"] for d in out}
    assert "C++" in skills
    assert "C" not in skills


def test_bare_c_still_matches_when_standalone():
    out = extract_skills(requirement="", skill_tags="C")
    assert {"skill": "C", "source": "tag"} in out


def test_empty_inputs():
    assert extract_skills(requirement="", skill_tags="") == []
    assert extract_skills(requirement=None, skill_tags=None) == []


def test_case_insensitive_latin():
    out = extract_skills(requirement="后端使用 python 和 mysql", skill_tags="")
    skills = {d["skill"] for d in out}
    assert "Python" in skills
    assert "MySQL" in skills
