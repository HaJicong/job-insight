from jobclean.cleaners.city import resolve_city, resolve_country


# --- backward-compatible shim still works -------------------------------
def test_known_mainland_city():
    assert resolve_country("深圳") == ("中国", 1)
    assert resolve_country("北京") == ("中国", 1)


def test_known_overseas_city():
    assert resolve_country("新加坡") == ("新加坡", 0)
    assert resolve_country("帕罗奥多") == ("美国", 0)


def test_hong_kong_is_not_domestic():
    assert resolve_country("香港") == ("中国香港", 0)


def test_unknown_city():
    assert resolve_country("火星") == ("未知", 0)
    assert resolve_country("") == ("未知", 0)
    assert resolve_country(None) == ("未知", 0)


# --- new structured resolution ------------------------------------------
def test_resolve_city_adds_province():
    info = resolve_city("深圳")
    assert info["city"] == "深圳"
    assert info["province"] == "广东"
    assert info["country"] == "中国"
    assert info["is_china"] == 1


def test_resolve_city_strips_suffix():
    # "深圳市" must canonicalize to "深圳".
    assert resolve_city("深圳市")["city"] == "深圳"
    assert resolve_city("北京市")["city"] == "北京"


def test_resolve_city_splits_district():
    info = resolve_city("深圳·南山区")
    assert info["city"] == "深圳"
    assert info["district"] == "南山区"
    assert info["province"] == "广东"


def test_resolve_city_district_dash_separator():
    info = resolve_city("杭州-余杭")
    assert info["city"] == "杭州"
    assert info["district"] == "余杭"


def test_resolve_city_overseas_not_china():
    info = resolve_city("新加坡")
    assert info["is_china"] == 0
    assert info["country"] == "新加坡"


def test_resolve_city_municipality_province_is_self():
    assert resolve_city("上海")["province"] == "上海"


def test_resolve_city_unknown_keeps_head():
    info = resolve_city("某某城")
    assert info["city"] == "某某城"
    assert info["is_china"] == 0
    assert info["province"] == ""


def test_resolve_city_blank():
    info = resolve_city("")
    assert info["city"] == ""
    assert info["is_china"] == 0


# --- dirty-data guards: country name / "远程" wrongly placed in city col ----
def test_country_name_with_remote_is_not_a_city():
    info = resolve_city("泰国·远程")
    assert info["city"] == ""
    assert info["district"] == ""
    assert info["is_china"] == 0
    assert info["country"] == "泰国"


def test_bare_remote_is_not_a_city():
    info = resolve_city("远程")
    assert info["city"] == ""
    assert info["is_china"] == 0


def test_country_name_head_cleared_but_country_recovered():
    info = resolve_city("美国")
    assert info["city"] == ""
    assert info["country"] == "美国"
    assert info["is_china"] == 0


def test_china_country_name_keeps_china_flag():
    info = resolve_city("中国")
    assert info["city"] == ""
    assert info["country"] == "中国"
    assert info["is_china"] == 1


def test_nationwide_word_is_not_a_city():
    assert resolve_city("全国")["city"] == ""
