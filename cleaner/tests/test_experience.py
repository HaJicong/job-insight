from jobclean.cleaners.experience import parse_experience


def test_chinese_phrase_with_above():
    assert parse_experience("三年以上工作经验") == (3, None)
    assert parse_experience("五年以上工作经验") == (5, None)
    assert parse_experience("十年以上工作经验") == (10, None)


def test_chinese_two():
    assert parse_experience("两年以上工作经验") == (2, None)


def test_unlimited_phrases():
    assert parse_experience("不限") == (None, None)
    assert parse_experience("经验不限") == (None, None)
    assert parse_experience("") == (None, None)
    assert parse_experience(None) == (None, None)


def test_numeric_range():
    assert parse_experience("3-5年") == (3, 5)
    assert parse_experience("3~5年") == (3, 5)


def test_below_is_entry_level_band():
    # "1年以下" is an entry-level (0, 1) band, NOT "no signal" like 不限,
    # and NOT exactly 1 year like the bare "1年" phrase.
    assert parse_experience("1年以下") == (0, 1)
    assert parse_experience("一年以下") == (0, 1)
    assert parse_experience("3年以下") == (0, 3)


def test_unknown_falls_through():
    assert parse_experience("应届生") == (None, None)
