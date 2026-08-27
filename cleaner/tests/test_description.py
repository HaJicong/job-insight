"""Tests for the five-step description segmentation cascade.

Covers both data-source shapes (Tencent multi-paragraph / positional, Zhilian
single-paragraph / title-driven), the quality self-check, and the LLM fallback
with its grounding guard.  No test touches the network: the LLM path is always
driven by an in-process fake client.
"""

from __future__ import annotations

import json

from jobclean.cleaners.description import (
    _segment_quality,
    split_description,
)
from jobclean.llm import LLMClient

# --- fakes ------------------------------------------------------------------


class _ScriptedClient(LLMClient):
    """A fake LLM client that returns a fixed string and counts calls."""

    def __init__(self, reply: str) -> None:
        self.reply = reply
        self.calls = 0

    def chat(self, messages: list[dict]) -> str:
        self.calls += 1
        return self.reply


def _json_reply(responsibility: str, requirement: str) -> str:
    return json.dumps(
        {"responsibility": responsibility, "requirement": requirement},
        ensure_ascii=False,
    )


# --- existing rule-path behavior (preserved) --------------------------------


def test_two_paragraph_input():
    raw = "1. 负责后端服务开发\n2. 维护核心业务系统\n\n1. 本科以上学历\n2. 三年以上Java经验"
    parts = split_description(raw)
    assert "负责后端服务开发" in parts["responsibility"]
    assert "本科以上学历" in parts["requirement"]
    assert parts["extra"] == ""
    assert parts["cleaned"]


def test_three_paragraph_input_uses_extra():
    raw = "1. 职责...\n\n1. 任职要求...\n\n团队介绍..."
    parts = split_description(raw)
    assert "职责" in parts["responsibility"]
    assert "任职要求" in parts["requirement"]
    assert "团队介绍" in parts["extra"]


def test_keyword_routing():
    raw = "团队介绍...\n\n1. 任职要求...\n\n1. 工作内容..."
    parts = split_description(raw)
    assert "工作内容" in parts["responsibility"]
    assert "任职要求" in parts["requirement"]
    assert "团队介绍" in parts["extra"]


def test_empty_input():
    empty = {
        "cleaned": "",
        "responsibility": "",
        "requirement": "",
        "extra": "",
        "_seg_method": "rule",
        "_seg_confidence": 0.0,
    }
    assert split_description("") == empty
    assert split_description(None) == empty


def test_normalizes_carriage_returns():
    parts = split_description("职责\r\n职责2\r\n\r\n要求\r\n要求2")
    assert "\r" not in parts["cleaned"]
    assert "职责" in parts["responsibility"]
    assert "要求" in parts["requirement"]


# --- new key contract -------------------------------------------------------


def test_result_always_has_six_keys():
    parts = split_description("随便一段没有结构的描述文字内容")
    assert set(parts) == {
        "cleaned",
        "responsibility",
        "requirement",
        "extra",
        "_seg_method",
        "_seg_confidence",
    }
    assert parts["_seg_method"] == "rule"
    assert isinstance(parts["_seg_confidence"], float)


# --- Tencent: multi-paragraph, no titles, positional fallback ---------------


def test_tencent_positional_split_no_titles():
    # Real Tencent shape: \n\n-joined blocks, no section headers; the boilerplate
    # third block must land in extra, not requirement.
    raw = (
        "1.负责精品游戏的发行对接；\n2.探索拓展新的发行能力。\n\n"
        "1.本科及以上学历，1年以上游戏发行运营相关工作经历；\n"
        "2.具备数据分析能力，工作自驱力强。\n\n"
        "“用户为本，科技向善”，是写在每位产品人心中的一句箴言。"
    )
    parts = split_description(raw)
    assert "负责精品游戏的发行对接" in parts["responsibility"]
    assert "本科及以上学历" in parts["requirement"]
    assert "用户为本" in parts["extra"]
    assert parts["_seg_method"] == "rule"


# --- Zhilian: single \n\n-paragraph but internal title lines ---------------


def test_zhilian_single_paragraph_with_title_lines():
    # 86% of Zhilian is one paragraph organized by single-\n title lines.
    raw = (
        "岗位职责\n"
        "1. 根据需求完成功能模块的设计、开发与测试；\n"
        "2. 参与核心业务模块、技术框架编码。\n"
        "任职要求\n"
        "1、本科及以上学历，计算机相关专业；\n"
        "2、精通C#、SQL，熟悉.NetCore。"
    )
    parts = split_description(raw)
    assert "根据需求完成功能模块" in parts["responsibility"]
    assert parts["responsibility"].startswith("岗位职责")
    assert "本科及以上学历" in parts["requirement"]
    assert "精通C#" in parts["requirement"]
    # The requirement block must not leak into responsibility.
    assert "本科及以上学历" not in parts["responsibility"]
    assert parts["_seg_method"] == "rule"


def test_zhilian_bracketed_title_lines():
    # Decorative wrappers like 【...】 around a header must still route.
    raw = (
        "【岗位职责】\n"
        "1、负责卡牌战斗全流程测试；\n"
        "2、主攻回合制战斗与AI怪物。\n"
        "【任职要求】\n"
        "1、3年以上测试经验，熟悉自动化测试；\n"
        "2、本科及以上学历。"
    )
    parts = split_description(raw)
    assert "负责卡牌战斗全流程测试" in parts["responsibility"]
    assert "3年以上测试经验" in parts["requirement"]
    assert "本科及以上学历" in parts["requirement"]


def test_zhilian_welfare_tail_goes_to_extra():
    raw = (
        "岗位职责\n负责系统开发与维护工作内容。\n"
        "任职要求\n本科以上学历，三年开发经验，精通Java。\n"
        "职位福利：五险一金、带薪年假、定期体检。"
    )
    parts = split_description(raw)
    assert "负责系统开发与维护" in parts["responsibility"]
    assert "本科以上学历" in parts["requirement"]
    assert "五险一金" in parts["extra"]
    assert "五险一金" not in parts["requirement"]


def test_bare_title_req_loses_to_later_body_segment():
    # A stray blank line splits "任职要求:" from its body, and a second
    # "岗位职责:/任职要求" block follows. The empty "任职要求:" header must NOT
    # claim the requirement slot over the later block that carries real content.
    raw = (
        "职位描述：\n1、数据收集抓取；\n2、研究反爬策略\n\n"
        "任职要求：\n岗位职责：\n1、开发盗版监测产品。\n"
        "任职要求\n1、熟练掌握Python，具备扎实的编程基础；\n"
        "2、本科以上学历，三年经验。"
    )
    parts = split_description(raw)
    # The real requirement body wins; the bare header is not the whole slot.
    assert "熟练掌握Python" in parts["requirement"]
    assert parts["requirement"].strip() != "任职要求："
    # No content is dropped: the bare header survives somewhere in the output.
    whole = parts["responsibility"] + parts["requirement"] + parts["extra"]
    assert "数据收集抓取" in whole


# --- quality self-check -----------------------------------------------------


def test_quality_flags_single_segment_low():
    # Only a responsibility, no requirement -> low confidence, not ok.
    ok, conf = _segment_quality("负责一些日常的开发工作内容", "")
    assert not ok
    assert conf < 0.6


def test_quality_flags_bare_title_requirement():
    # A "requirement" that is only its own header line (body got lost) must be
    # judged low quality so the LLM fallback can repair it.
    for header in ("任职要求：", "岗位要求", "Qualifications:", "Requirements:"):
        ok, conf = _segment_quality("负责日常的系统开发与维护工作", header)
        assert not ok, header
        assert conf < 0.6, header


def test_quality_keeps_inline_title_and_body_requirement():
    # Title and body share one line ("任职要求:本科以上..."). The title strip must
    # NOT delete the body, so this real requirement stays high quality.
    for req in (
        "任职要求：本科以上学历，精通Python，三年以上经验，熟悉分布式系统",
        "【任职要求】1、计算机相关专业；2、熟练掌握Java与Spring；3、三年经验",
        "职位要求:1、本科及以上学历；2、扎实的算法与数据结构基础",
    ):
        ok, conf = _segment_quality("负责后端服务的设计开发与维护工作", req)
        assert ok, req
        assert conf >= 0.6, req


def test_quality_flags_requirement_without_signals():
    # A "requirement" that is just boilerplate with no signal words.
    ok, conf = _segment_quality("负责日常开发工作", "我们是一家伟大的公司期待你")
    assert not ok


def test_quality_accepts_real_requirement():
    ok, conf = _segment_quality(
        "负责后端服务开发与维护",
        "本科及以上学历，三年以上经验，精通Java，熟悉分布式系统",
    )
    assert ok
    assert conf >= 0.6


def test_zhilian_no_title_single_paragraph_stays_rule_without_client():
    # No headers, one blob: self-check should judge it low quality, but with no
    # llm_client we still return the rule result tagged _seg_method == "rule".
    raw = (
        "我们正在寻找一位充满热情的工程师，一起打造创新的软件系统。"
        "你将参与系统功能的设计和开发，期待你的加入。"
    )
    parts = split_description(raw)
    ok, _ = _segment_quality(parts["responsibility"], parts["requirement"])
    assert not ok
    assert parts["_seg_method"] == "rule"
    assert parts["responsibility"]  # the blob still surfaces as responsibility


# --- LLM fallback path ------------------------------------------------------


def test_llm_path_used_when_rule_low_quality_and_grounded(tmp_path, monkeypatch):
    # Force the cache into a temp dir so the test never reads/writes repo data.
    monkeypatch.chdir(tmp_path)
    # A blob with both halves run together on one line: rule split collapses to
    # one segment (low quality) so the LLM is consulted.
    raw = "负责后端服务的设计开发与维护 本科以上学历三年经验精通Java熟悉分布式系统"
    # The fake returns substrings that ARE present in the cleaned source.
    client = _ScriptedClient(
        _json_reply("负责后端服务的设计开发与维护", "本科以上学历三年经验精通Java熟悉分布式系统")
    )
    parts = split_description(raw, llm_client=client)
    assert client.calls == 1
    assert parts["_seg_method"] == "llm"
    assert "负责后端服务" in parts["responsibility"]
    assert "本科以上学历" in parts["requirement"]


def test_llm_not_called_when_rule_is_high_quality():
    raw = (
        "岗位职责\n负责后端服务开发与维护工作。\n"
        "任职要求\n本科及以上学历，三年以上经验，精通Java，熟悉分布式系统。"
    )
    client = _ScriptedClient(_json_reply("X", "Y"))
    parts = split_description(raw, llm_client=client)
    assert client.calls == 0
    assert parts["_seg_method"] == "rule"


def test_llm_hallucination_falls_back_to_rule(tmp_path, monkeypatch):
    monkeypatch.chdir(tmp_path)
    raw = "负责后端服务的设计开发与维护 本科以上学历三年经验精通Java熟悉分布式系统"
    # The fake returns text that does NOT appear in the source -> grounding fails.
    client = _ScriptedClient(
        _json_reply("这是模型编造的职责完全不在原文里", "这也是凭空捏造的任职要求内容")
    )
    parts = split_description(raw, llm_client=client)
    assert client.calls == 1
    # Grounding rejects the hallucination; we keep the rule split.
    assert parts["_seg_method"] in {"fallback", "rule"}
    assert "编造" not in parts["responsibility"]
    assert "捏造" not in parts["requirement"]


def test_llm_grounding_tolerates_whitespace_differences(tmp_path, monkeypatch):
    monkeypatch.chdir(tmp_path)
    raw = "负责后端服务的设计开发与维护 本科以上学历三年经验精通Java熟悉分布式系统"
    # Same content, but the model re-spaced it -- grounding is whitespace-insensitive.
    client = _ScriptedClient(
        _json_reply("负责后端服务的设计开发与维护", "本科以上学历 三年经验 精通Java 熟悉分布式系统")
    )
    parts = split_description(raw, llm_client=client)
    assert parts["_seg_method"] == "llm"
    assert "分布式系统" in parts["requirement"]


def test_llm_bad_json_falls_back(tmp_path, monkeypatch):
    monkeypatch.chdir(tmp_path)
    raw = "负责后端服务的设计开发与维护 本科以上学历三年经验精通Java熟悉分布式系统"
    client = _ScriptedClient("这不是JSON，只是一段普通文字。")
    parts = split_description(raw, llm_client=client)
    assert parts["_seg_method"] in {"fallback", "rule"}
    # The original rule content survives.
    assert parts["responsibility"]
