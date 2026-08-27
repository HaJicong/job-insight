from jobclean.cleaners.tags import parse_tags


def test_full_three_part_tencent_tag():
    parsed = parse_tags("IEG;技术;HI-端游-海外版")
    assert parsed == {"org_unit": "IEG", "job_family": "技术", "product": "HI-端游-海外版"}


def test_only_bg_and_family():
    parsed = parse_tags("CSIG;产品")
    assert parsed["org_unit"] == "CSIG"
    assert parsed["job_family"] == "产品"
    assert parsed["product"] == ""


def test_unknown_first_slot_drops_org_unit():
    parsed = parse_tags("Acme;技术;ProductX")
    assert parsed["org_unit"] == ""
    assert parsed["job_family"] == "技术"
    assert parsed["product"] == "ProductX"


def test_empty_tag():
    assert parse_tags("") == {"org_unit": "", "job_family": "", "product": ""}
    assert parse_tags(None) == {"org_unit": "", "job_family": "", "product": ""}


def test_zhilian_source_does_not_positional_split():
    # Zhilian's `tags` is not a BG;职类;产品 triple — skills live in
    # `skill_tags`, perks in `welfare_tags`. Splitting it here would be wrong,
    # so all three structured slots must stay empty.
    parsed = parse_tags("Python;Java;五险一金", source="zhilian")
    assert parsed == {"org_unit": "", "job_family": "", "product": ""}


def test_tencent_source_explicit():
    parsed = parse_tags("WXG;技术;微信", source="tencent")
    assert parsed["org_unit"] == "WXG"
    assert parsed["job_family"] == "技术"
    assert parsed["product"] == "微信"


def test_unknown_source_is_conservative():
    assert parse_tags("IEG;技术;X", source="boss") == {
        "org_unit": "",
        "job_family": "",
        "product": "",
    }
