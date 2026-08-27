from jobclean.cleaners.title import normalize_title


def test_strips_hash_wrap():
    assert normalize_title("#QQ游戏中心-发行运营#") == "QQ游戏中心-发行运营"


def test_strips_numeric_prefix():
    assert normalize_title("27260-土建工程师") == "土建工程师"


def test_full_width_to_half_width():
    assert normalize_title("Ｐｙｔｈｏｎ 工程师") == "Python 工程师"


def test_collapses_whitespace():
    assert normalize_title("数据   分析\t师") == "数据 分析 师"


def test_empty_inputs():
    assert normalize_title("") == ""
    assert normalize_title(None) == ""
