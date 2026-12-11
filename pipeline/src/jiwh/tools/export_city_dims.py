"""导出 dims/dim_city.csv 与 dims/dim_city_alias.csv（D2 运行一次，结果入库，之后只增不改）。

两个来源：
1. 旧 jobclean 城市字典（93 个标准城市 + 别名 + 海外城市 + 国家名/「远程」「全国」等非城市词）：
   每个写法都调用 `resolve_city()` 取结果，保证 Hive 查表与旧 Python 解析逐条一致。
2. 本地地图 GeoJSON 目录（可选，前端打包用的同一份数据：全国文件 + 各省 `<adcode>_full.json`）：
   补齐旧字典没有的地级市（旧代码把它们判为「未知、非中国」），并提供经纬度（`center` 属性）。
   这是有意的口径改进，在一致性比对中登记为「已知差异」。

用法：python -m jiwh.tools.export_city_dims --out dims --tier-csv dims/city_tier.csv [--geojson-dir <目录>]
"""

from __future__ import annotations

import argparse
import csv
import json
import re
from pathlib import Path

from jobclean.cleaners import city as C

REGION = {
    "华北": "北京 天津 河北 山西 内蒙古", "东北": "辽宁 吉林 黑龙江",
    "华东": "上海 江苏 浙江 安徽 福建 江西 山东", "华中": "河南 湖北 湖南",
    "华南": "广东 广西 海南", "西南": "重庆 四川 贵州 云南 西藏",
    "西北": "陕西 甘肃 青海 宁夏 新疆", "港澳台": "香港 澳门 台湾",
}
PROVINCE_REGION = {p: r for r, ps in REGION.items() for p in ps.split()}
MUNICIPALITIES = {"北京", "上海", "天津", "重庆"}
# 港澳台在全国文件中只有省级要素，补三个城市中心点
EXTRA_CENTERS = {"香港": (114.1694, 22.3193), "澳门": (113.5439, 22.1987), "台北": (121.5654, 25.0330)}
ETHNIC = sorted(
    "苗族 侗族 布依族 土家族 藏族 羌族 彝族 傣族 景颇族 白族 傈僳族 哈尼族 壮族 回族 朝鲜族 蒙古族 蒙古 哈萨克 "
    "柯尔克孜 黎族 瑶族 纳西族 怒族 拉祜族 佤族 满族 维吾尔 塔吉克 锡伯族 土族 撒拉族 东乡族 裕固族".split(),
    key=len, reverse=True,
)


def short_province(name: str) -> str:
    for suffix in ("特别行政区", "维吾尔自治区", "壮族自治区", "回族自治区", "自治区", "省", "市"):
        if name.endswith(suffix):
            return name[: -len(suffix)]
    return name


def city_spellings(full: str) -> tuple[str, list[str]]:
    """'黔东南苗族侗族自治州' → ('黔东南', ['黔东南苗族侗族自治州', '黔东南苗族侗族', '黔东南'])。"""
    names = [full]
    base = re.sub(r"(市|地区|盟)$", "", full)
    if base.endswith("自治州"):
        base = base[: -3]
        names.append(base)
        changed = True
        while changed:
            changed = False
            for e in ETHNIC:
                if base.endswith(e) and len(base) > len(e) + 1:
                    base, changed = base[: -len(e)], True
                    break
    names.append(base)
    return base, list(dict.fromkeys(names))


def from_geojson(geo_dir: Path) -> tuple[dict[str, tuple[str, float, float]], dict[str, str]]:
    """返回 {标准城市: (省份, lng, lat)} 与 {写法: 标准城市}。"""
    country = json.loads((geo_dir / "100000_full.json").read_text(encoding="utf-8"))
    provinces = {}
    cities: dict[str, tuple[str, float, float]] = {}
    spell: dict[str, str] = {}
    for f in country["features"]:
        p = f["properties"]
        if not p.get("adcode") or not p.get("name"):
            continue
        prov = short_province(p["name"])
        provinces[str(p["adcode"])] = prov
        if prov in MUNICIPALITIES:
            cities[prov] = (prov, *p["center"])
    for code, prov in provinces.items():
        path = geo_dir / f"{code}_full.json"
        if prov in MUNICIPALITIES or not path.exists():
            continue
        for f in json.loads(path.read_text(encoding="utf-8"))["features"]:
            p = f["properties"]
            if not p.get("name") or not p.get("center"):
                continue
            canon, names = city_spellings(p["name"])
            cities.setdefault(canon, (prov, round(p["center"][0], 4), round(p["center"][1], 4)))
            for n in names:
                spell.setdefault(n, canon)
    return cities, spell


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", type=Path, required=True)
    ap.add_argument("--tier-csv", type=Path)
    ap.add_argument("--geojson-dir", type=Path)
    args = ap.parse_args()

    tiers: dict[str, str] = {}
    if args.tier_csv:
        with args.tier_csv.open(encoding="utf-8") as f:
            tiers = {r["city"]: r["city_tier"] for r in csv.DictReader(f)}
    geo, geo_spell = from_geojson(args.geojson_dir) if args.geojson_dir else ({}, {})

    alias: dict[str, dict] = {}
    legacy = set(C._CITY_TO_PROVINCE) | set(C._CITY_ALIASES) | set(C._OVERSEAS_CITY_TO_COUNTRY)
    legacy |= set(C._COUNTRY_NAME_TO_COUNTRY) | set(C._NON_CITY_WORDS)
    for raw in sorted(legacy):
        r = C.resolve_city(raw)
        domestic_like = r["country"] in ("中国", "中国香港", "中国澳门", "中国台湾")
        kind = "noncity" if not r["city"] else "overseas" if not domestic_like else "city" if raw == r["city"] else "alias"
        alias[raw] = {"alias_name": raw, "city": r["city"], "province": r["province"], "country": r["country"],
                      "is_china": r["is_china"], "kind": kind, "source": "jobclean"}
    for raw, canon in sorted(geo_spell.items()):
        if raw in alias or C.resolve_city(raw)["province"]:
            continue  # 旧字典已覆盖（含去后缀命中）的写法保持旧结果
        prov = geo[canon][0]
        alias[raw] = {"alias_name": raw, "city": canon, "province": prov, "country": "中国", "is_china": 1,
                      "kind": "city" if raw == canon else "alias", "source": "geojson"}

    cities = {name: prov for name, prov in C._CITY_TO_PROVINCE.items()}
    for name, (prov, _, _) in geo.items():
        cities.setdefault(name, prov)
    city_rows = []
    for name, prov in sorted(cities.items()):
        lng, lat = (geo[name][1], geo[name][2]) if name in geo else EXTRA_CENTERS.get(name, ("", ""))
        city_rows.append({"city": name, "province": prov, "region": PROVINCE_REGION.get(prov, "未知"),
                          "city_tier": tiers.get(name, "其他"), "lng": lng, "lat": lat,
                          "source": "jobclean" if name in C._CITY_TO_PROVINCE else "geojson"})

    args.out.mkdir(parents=True, exist_ok=True)
    for fname, rows in (("dim_city_alias.csv", list(alias.values())), ("dim_city.csv", city_rows)):
        with (args.out / fname).open("w", newline="", encoding="utf-8") as f:
            w = csv.DictWriter(f, fieldnames=list(rows[0]))
            w.writeheader()
            w.writerows(rows)
    no_geo = [r["city"] for r in city_rows if r["lng"] == ""]
    print(f"dim_city={len(city_rows)} dim_city_alias={len(alias)} 缺经纬度={len(no_geo)} {no_geo}")


if __name__ == "__main__":
    main()
