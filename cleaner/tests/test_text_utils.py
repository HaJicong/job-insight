from jobclean.cleaners.text_utils import (
    clean_text,
    collapse_inline_whitespace,
    normalize_line_endings,
    normalize_unicode,
    strip_html,
    strip_leading_bullets,
    strip_zero_width,
)


def test_crlf_and_cr_become_lf():
    # Windows CRLF and old-Mac CR must both fold to a single LF so that
    # downstream "\n\n" paragraph splitting is platform-independent.
    assert normalize_line_endings("a\r\nb\rc") == "a\nb\nc"


def test_three_or_more_blank_lines_collapse():
    assert normalize_line_endings("a\n\n\n\nb") == "a\n\nb"


def test_full_width_folds_to_half_width():
    # Full-width digits, letters, and parentheses -> half-width via NFKC.
    assert normalize_unicode("ＡＢＣ１２３（）") == "ABC123()"


def test_zero_width_chars_removed():
    assert strip_zero_width("Py​thon﻿") == "Python"


def test_strip_html_block_tags_become_breaks():
    out = strip_html("<p>职责</p><li>要求</li>")
    assert "<" not in out
    assert "职责" in out and "要求" in out


def test_strip_html_unescapes_entities():
    assert strip_html("A&amp;B&nbsp;C").replace("\xa0", " ") == "A&B C"


def test_collapse_inline_whitespace_keeps_newlines():
    assert collapse_inline_whitespace("a   b\n c　　d") == "a b\nc d"


def test_strip_leading_bullets_variants():
    raw = "1. 负责开发\n2、维护系统\n① 第三项\n• 第四项\n- 第五项"
    out = strip_leading_bullets(raw)
    assert out == "负责开发\n维护系统\n第三项\n第四项\n第五项"


def test_clean_text_end_to_end():
    raw = "<p>１．负责　开发</p>\r\n<p>系统​维护</p>"
    out = clean_text(raw, drop_bullets=True)
    assert "<" not in out
    assert "​" not in out
    assert "\r" not in out
    assert "负责 开发" in out
    assert "系统维护" in out


def test_clean_text_handles_none():
    assert clean_text(None) == ""
