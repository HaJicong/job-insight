from jobclean.cleaners.education import parse_education


def test_benke():
    assert parse_education("本科") == "本科"


def test_dazhuan_variants():
    assert parse_education("大专") == "大专"
    assert parse_education("专科") == "大专"


def test_shuoshi_variants():
    assert parse_education("硕士") == "硕士"
    assert parse_education("研究生") == "硕士"


def test_boshi():
    assert parse_education("博士") == "博士"


def test_buxian_variants():
    assert parse_education("不限") == "不限"
    assert parse_education("学历不限") == "不限"


def test_empty_and_none():
    assert parse_education("") == ""
    assert parse_education("   ") == ""
    assert parse_education(None) == ""


def test_subcollege_levels_fall_through_to_empty():
    # 高中/中专/中技/初中/其他 have no enum slot; we decline to guess.
    assert parse_education("高中") == ""
    assert parse_education("中专/中技") == ""
    assert parse_education("初中及以下") == ""
    assert parse_education("其他") == ""


def test_highest_level_wins_on_compound():
    # A compound mentioning a higher tier resolves to that tier.
    assert parse_education("硕士及以上") == "硕士"
    assert parse_education("本科及以上学历") == "本科"
