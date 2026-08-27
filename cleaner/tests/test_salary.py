from jobclean.cleaners.salary import parse_salary


def test_wan_range():
    # 万 = 10000, shared across both sides.
    assert parse_salary("4-6万") == (40000, 60000)
    assert parse_salary("1-1.5万") == (10000, 15000)
    assert parse_salary("1.5-3万") == (15000, 30000)


def test_k_range_case_insensitive():
    assert parse_salary("15-25K") == (15000, 25000)
    assert parse_salary("15-25k") == (15000, 25000)


def test_annual_bonus_suffix_not_folded_into_monthly():
    # "·13薪" is a year-end bonus (extra payouts), never added to the month.
    assert parse_salary("15-25K·13薪") == (15000, 25000)
    assert parse_salary("1.5-3万·14薪") == (15000, 30000)
    assert parse_salary("8000-12000元·20薪") == (8000, 12000)


def test_yuan_range_already_in_yuan():
    assert parse_salary("8000-13000元") == (8000, 13000)
    assert parse_salary("7000-9000元") == (7000, 9000)


def test_mixed_units_per_side():
    # 8千 = 8000, 1.2万 = 12000.
    assert parse_salary("8千-1.2万") == (8000, 12000)


def test_negotiable_empty_and_none():
    assert parse_salary("面议") == (None, None)
    assert parse_salary("") == (None, None)
    assert parse_salary(None) == (None, None)
    assert parse_salary("薪资面议") == (None, None)


def test_per_unit_rates_are_not_monthly():
    # Day/week rates must not be reported as a monthly salary.
    assert parse_salary("200-300元/天") == (None, None)
    assert parse_salary("2000-4000元/周") == (None, None)
    assert parse_salary("600元/天") == (None, None)


def test_single_value_and_bounds():
    assert parse_salary("2000元") == (2000, 2000)
    assert parse_salary("1000元以下") == (None, 1000)
    assert parse_salary("2万以上") == (20000, None)


def test_full_width_digits_fold():
    # NFKC normalizes full-width input to half-width before parsing.
    assert parse_salary("１-２万") == (10000, 20000)
