"""Resolve a raw city string to a normalized Chinese city + province + district.

This replaces the old country-only logic. The competition targets mainland
China job postings, so the goal here is twofold:

1. **Filter**: decide whether a posting is a mainland-China job (multi-signal
   voting in ``country.py`` uses this plus URL/language). Overseas postings get
   dropped from the AI-ready output.
2. **Normalize to a concrete city**: the final field must be a specific,
   canonical city name (e.g. "深圳市" -> "深圳", "深圳·南山区" -> city="深圳" +
   district="南山区"), so downstream graph/analysis can group by city reliably.

The dictionary below is a pragmatic GB/T 2260-style table: prefecture-level
cities keyed to their province, plus common aliases. It is not exhaustive but
covers the municipalities, all provincial capitals, and the major tech hubs
that dominate the data. Unknown-but-Chinese-looking names degrade gracefully.
"""

from __future__ import annotations

import re

# canonical_city -> province (省/直辖市/自治区)
_CITY_TO_PROVINCE: dict[str, str] = {
    # 直辖市
    "北京": "北京", "上海": "上海", "天津": "天津", "重庆": "重庆",
    # 广东
    "广州": "广东", "深圳": "广东", "珠海": "广东", "佛山": "广东",
    "东莞": "广东", "中山": "广东", "惠州": "广东", "汕头": "广东",
    "江门": "广东", "湛江": "广东", "肇庆": "广东",
    # 江苏
    "南京": "江苏", "苏州": "江苏", "无锡": "江苏", "常州": "江苏",
    "南通": "江苏", "徐州": "江苏", "扬州": "江苏", "盐城": "江苏",
    "镇江": "江苏", "泰州": "江苏",
    # 浙江
    "杭州": "浙江", "宁波": "浙江", "温州": "浙江", "嘉兴": "浙江",
    "绍兴": "浙江", "金华": "浙江", "台州": "浙江", "湖州": "浙江",
    # 山东
    "济南": "山东", "青岛": "山东", "烟台": "山东", "潍坊": "山东",
    "临沂": "山东", "淄博": "山东", "威海": "山东", "济宁": "山东",
    # 四川
    "成都": "四川", "绵阳": "四川", "宜宾": "四川", "泸州": "四川",
    # 湖北
    "武汉": "湖北", "宜昌": "湖北", "襄阳": "湖北",
    # 湖南
    "长沙": "湖南", "株洲": "湖南", "湘潭": "湖南", "衡阳": "湖南",
    # 福建
    "福州": "福建", "厦门": "福建", "泉州": "福建", "漳州": "福建",
    # 河南
    "郑州": "河南", "洛阳": "河南", "南阳": "河南",
    # 河北
    "石家庄": "河北", "唐山": "河北", "保定": "河北", "廊坊": "河北",
    # 安徽
    "合肥": "安徽", "芜湖": "安徽", "蚌埠": "安徽",
    # 陕西
    "西安": "陕西", "咸阳": "陕西", "宝鸡": "陕西",
    # 辽宁
    "沈阳": "辽宁", "大连": "辽宁", "鞍山": "辽宁",
    # 江西
    "南昌": "江西", "赣州": "江西", "九江": "江西",
    # 云南 / 贵州 / 广西 / 山西 / 甘肃 / 黑龙江 / 吉林 / 内蒙古 / 海南 / 新疆 / 宁夏 / 青海 / 西藏
    "昆明": "云南", "贵阳": "贵州", "南宁": "广西", "桂林": "广西",
    "太原": "山西", "兰州": "甘肃", "哈尔滨": "黑龙江", "长春": "吉林",
    "呼和浩特": "内蒙古", "海口": "海南", "三亚": "海南", "乌鲁木齐": "新疆",
    "银川": "宁夏", "西宁": "青海", "拉萨": "西藏",
    # 港澳台
    "香港": "香港", "澳门": "澳门", "台北": "台湾",
}

# alias -> canonical city
_CITY_ALIASES: dict[str, str] = {
    "北京市": "北京", "上海市": "上海", "天津市": "天津", "重庆市": "重庆",
    "深圳市": "深圳", "广州市": "广州", "杭州市": "杭州", "成都市": "成都",
    "南京市": "南京", "武汉市": "武汉", "西安市": "西安", "苏州市": "苏州",
    "西雅图市": "西雅图",  # guard: keep overseas separate (handled below)
}

# Overseas cities seen in the Tencent dump -> country, for filtering.
_OVERSEAS_CITY_TO_COUNTRY: dict[str, str] = {
    "新加坡": "新加坡", "东京": "日本", "首尔": "韩国", "伦敦": "英国",
    "帕罗奥多": "美国", "洛杉矶": "美国", "纽约": "美国", "西雅图": "美国",
    "旧金山": "美国", "圣克拉拉": "美国", "吉隆坡": "马来西亚", "曼谷": "泰国",
    "雅加达": "印度尼西亚", "悉尼": "澳大利亚", "墨尔本": "澳大利亚",
    "多伦多": "加拿大", "温哥华": "加拿大", "巴黎": "法国", "柏林": "德国",
    "阿姆斯特丹": "荷兰", "迪拜": "阿联酋", "圣保罗": "巴西",
}
# Drop the bad guard alias we only added to illustrate intent.
_CITY_ALIASES.pop("西雅图市", None)

# Country names and non-city words that show up in the `city` column as dirty
# data (e.g. "泰国·远程", "全国", "远程"). When the head token is one of these
# it is NOT a city: clear the city field but still recover the country/China
# flag when the token is a recognizable country name.
_COUNTRY_NAME_TO_COUNTRY: dict[str, str] = {
    "中国": "中国", "泰国": "泰国", "日本": "日本", "美国": "美国",
    "新加坡": "新加坡", "韩国": "韩国", "英国": "英国", "德国": "德国",
    "法国": "法国", "澳大利亚": "澳大利亚", "加拿大": "加拿大",
    "印度尼西亚": "印度尼西亚", "印尼": "印度尼西亚", "马来西亚": "马来西亚",
    "越南": "越南", "巴西": "巴西", "阿联酋": "阿联酋", "荷兰": "荷兰",
}
_NON_CITY_WORDS = {"远程", "remote", "全国", "海外", "异地", "不限", "线上"}
_NON_CITY_TOKENS = set(_COUNTRY_NAME_TO_COUNTRY) | _NON_CITY_WORDS


def _is_non_city(token: str) -> bool:
    return token in _COUNTRY_NAME_TO_COUNTRY or token.lower() in _NON_CITY_WORDS
_SUFFIX_RE = re.compile(r"(市|地区|自治州|盟)$")
# Separators that introduce a district: "深圳·南山区", "深圳-南山", "深圳 南山区".
_DISTRICT_SPLIT_RE = re.compile(r"[·\-—\s/,，、]+")


def _canonicalize(name: str) -> str:
    """Map a raw city token to a canonical city name."""
    name = name.strip()
    if name in _CITY_TO_PROVINCE or name in _OVERSEAS_CITY_TO_COUNTRY:
        return name
    if name in _CITY_ALIASES:
        return _CITY_ALIASES[name]
    stripped = _SUFFIX_RE.sub("", name)
    if stripped in _CITY_TO_PROVINCE:
        return stripped
    return name


def resolve_city(raw_city: str) -> dict[str, object]:
    """Resolve a raw city label to structured geography.

    Returns a dict::

        {
            "city": "深圳",        # canonical city, "" if unresolved
            "district": "南山区",  # sub-city area when present, else ""
            "province": "广东",    # province for known Chinese cities, else ""
            "country": "中国",     # "中国" / overseas country / "未知"
            "is_china": 1,          # 1 only for mainland China
        }
    """
    blank = {"city": "", "district": "", "province": "", "country": "未知", "is_china": 0}
    if raw_city is None:
        return dict(blank)
    text = str(raw_city).strip()
    if not text:
        return dict(blank)

    # Split a possible "城市·区县" form. The first token is the city candidate.
    tokens = [t for t in _DISTRICT_SPLIT_RE.split(text) if t]
    head = tokens[0] if tokens else text
    district = tokens[1] if len(tokens) > 1 else ""

    # Guard against dirty data where a country name or "远程"/"全国" lands in the
    # city column (e.g. "泰国·远程"). These are not cities: clear city/district
    # but recover the country + China flag when the head is a known country.
    if _is_non_city(head):
        country = _COUNTRY_NAME_TO_COUNTRY.get(head, "未知")
        return {
            "city": "", "district": "", "province": "",
            "country": country, "is_china": 1 if country == "中国" else 0,
        }

    canonical = _canonicalize(head)

    if canonical in _OVERSEAS_CITY_TO_COUNTRY:
        country = _OVERSEAS_CITY_TO_COUNTRY[canonical]
        return {
            "city": canonical, "district": district, "province": "",
            "country": country, "is_china": 0,
        }

    if canonical in _CITY_TO_PROVINCE:
        province = _CITY_TO_PROVINCE[canonical]
        is_china = 0 if province in ("香港", "澳门", "台湾") else 1
        country = {
            "香港": "中国香港", "澳门": "中国澳门", "台湾": "中国台湾",
        }.get(province, "中国")
        return {
            "city": canonical, "district": district, "province": province,
            "country": country, "is_china": is_china,
        }

    # Unknown: keep the raw head as a best-effort city, mark country unknown.
    return {"city": head, "district": district, "province": "", "country": "未知", "is_china": 0}


def resolve_country(city: str) -> tuple[str, int]:
    """Backward-compatible shim: ``(country, is_domestic)``.

    Kept so existing callers/tests that only need the old two-value contract
    keep working while the pipeline migrates to :func:`resolve_city`.
    """
    info = resolve_city(city)
    return (str(info["country"]), int(info["is_china"]))
