import datetime
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import sources as s  # noqa: E402

CODES = {"DE", "CH", "LI", "BS", "FR", "GF", "PA", "XK"}


class FakeHolidays:
    """The slice of the python-holidays API the build uses."""
    __version__ = "0.0-test"

    class _H(dict):
        supported_languages = ("de", "en_US")
        default_language = "de"

    class _NoEn(dict):
        supported_languages = ("fr",)
        default_language = "fr"

    @classmethod
    def country_holidays(cls, cc, years, language=None):
        if cc == "XX":
            raise NotImplementedError
        if cc == "EMPTY":
            return cls._H()
        if cc == "FR":
            h = cls._NoEn()
            h[datetime.date(years[0], 7, 14)] = "Fete nationale"
            return h
        h = cls._H()
        for y in years + [years[-1] + 5]:  # a year outside the request must be filtered out
            h[datetime.date(y, 1, 1)] = "New Year's Day" if language == "en_US" else "Neujahr"
        return h


class ParseTests(unittest.TestCase):
    def test_zone1970_lists_every_country_of_a_multi_country_row_and_skips_comments(self):
        text = "# comment\nCH,DE,LI\t+4723+00832\tEurope/Zurich\tGermany (most areas)\nDE\t+5230+01322\tEurope/Berlin\n"
        self.assertEqual(s.parse_zone1970(text, CODES), {"CH": ["Europe/Zurich"], "DE": ["Europe/Zurich", "Europe/Berlin"], "LI": ["Europe/Zurich"]})

    def test_zone1970_refuses_an_odd_zone_id_instead_of_passing_it_on(self):
        with self.assertRaises(s.SourceError):
            s.parse_zone1970("DE\t+0+0\tEurope/Berlin; rm -rf\n", CODES)

    def test_currencies_keep_only_current_tender_codes(self):
        doc = {"supplemental": {"currencyData": {"region": {
            "PA": [{"PAB": {"_from": "1904-06-20"}}, {"USD": {"_from": "1904-06-20"}}],
            "DE": [{"DEM": {"_from": "1948", "_to": "2001-12-31"}}, {"EUR": {"_from": "1999-01-01"}}],
            "BS": [{"BSD": {"_from": "1966"}}, {"XXX": {"_from": "1970", "_tender": "false"}}],
            "ZZ": [{"EUR": {"_from": "1999"}}]}}}}
        self.assertEqual(s.parse_currencies(doc, CODES), {"PA": ["PAB", "USD"], "DE": ["EUR"], "BS": ["BSD"]})

    def test_currency_structure_change_fails_the_build(self):
        with self.assertRaises(s.SourceError):
            s.parse_currencies({"supplemental": {}}, CODES)

    def test_languages_split_official_and_regional_ordered_by_population(self):
        doc = {"supplemental": {"territoryInfo": {
            "CH": {"languagePopulation": {
                "fr": {"_populationPercent": "23", "_officialStatus": "official"},
                "de": {"_populationPercent": "74", "_officialStatus": "official"},
                "gsw": {"_populationPercent": "70", "_officialStatus": "de_facto_official"},
                "rm": {"_populationPercent": "0.5", "_officialStatus": "official_regional"},
                "en": {"_populationPercent": "40"}}},
            "FR": {"languagePopulation": {"br": {"_populationPercent": "1", "_officialStatus": "official_regional"}}}}}}
        self.assertEqual(s.parse_languages(doc, CODES), {"CH": {"official": ["de", "gsw", "fr"], "regional": ["rm"]}})

    def test_six_list_rejects_a_dtd_and_a_tiny_list(self):
        with self.assertRaises(s.SourceError):
            s.parse_six_codes(b'<!DOCTYPE x [<!ENTITY a "b">]><r/>')
        with self.assertRaises(s.SourceError):
            s.parse_six_codes(b"<r><Ccy>EUR</Ccy></r>")
        xml = "<r>" + "".join(f"<e><Ccy>A{i:02d}</Ccy></e>" for i in range(120)) + "</r>"
        self.assertEqual(len(s.parse_six_codes(xml.encode())), 120)


def rows(*pairs):
    return [(i, v) for i, v in pairs]


class WikidataTests(unittest.TestCase):
    def test_sparql_rows_turns_an_item_into_its_qid_and_keeps_a_literal(self):
        doc = {"results": {"bindings": [
            {"iso": {"value": "DE"}, "v": {"type": "uri", "value": "http://www.wikidata.org/entity/Q1123613"}},
            {"iso": {"value": "DE"}, "v": {"type": "literal", "value": "+49"}}]}}
        self.assertEqual(s.sparql_rows(doc), [("DE", "Q1123613"), ("DE", "+49")])

    def test_a_use_qualifier_makes_the_row_a_triple_and_a_bare_statement_stays_a_pair(self):
        doc = {"results": {"bindings": [
            {"iso": {"value": "CH"}, "v": {"type": "literal", "value": "117"},
             "use": {"type": "uri", "value": "http://www.wikidata.org/entity/Q35535"}},
            {"iso": {"value": "DE"}, "v": {"type": "literal", "value": "112"}}]}}
        self.assertEqual(s.sparql_rows(doc), [("CH", "117", "Q35535"), ("DE", "112")])

    ROLE_ROWS = [("CH", "112"), ("CH", "117", "Q35535"), ("CH", "118", "Q6498663"), ("CH", "144", "Q860447"),
                 ("CH", "1414", "Q860447"), ("CH", "1414", "Q34486"), ("CH", "145", "Q114953"),
                 ("JP", "119", "Q6498663"), ("JP", "119", "Q860447"), ("JP", "119", "Q35535"),
                 ("IN", "108", "Q5070802"), ("ZZ", "999", "Q35535"), ("FR", "15", "Q860447"), ("FR", "bad number", "Q35535")]

    def test_roles_are_kept_only_for_whitelisted_qualifiers_per_exact_number(self):
        nums, _ = s.wd_emergency(self.ROLE_ROWS, CODES | {"CH", "JP", "IN"})
        roles = s.wd_emergency_roles(self.ROLE_ROWS, CODES | {"CH", "JP", "IN"}, nums)
        self.assertEqual(roles["CH"], {"117": ["police"], "118": ["fire"], "1414": ["ambulance"], "144": ["ambulance"]})
        self.assertNotIn("112", roles["CH"])    # no qualifier: no label
        self.assertNotIn("145", roles["CH"])    # poisoning is not whitelisted
        self.assertNotIn("IN", roles)           # "emergency" is not whitelisted
        self.assertEqual(roles["JP"], {"119": ["ambulance", "fire", "police"]})  # several roles: all of them, sorted

    def test_a_country_whose_numbers_were_rejected_keeps_no_roles(self):
        nums, _ = s.wd_emergency(self.ROLE_ROWS, CODES | {"FR"})
        self.assertNotIn("FR", s.wd_emergency_roles(self.ROLE_ROWS, CODES | {"FR"}, nums))

    def test_emergency_numbers_pass_the_pattern_and_are_sorted(self):
        out, warn = s.wd_emergency(rows(("DE", "112"), ("DE", "110"), ("DE", "112"), ("FR", "15"), ("ZZ", "999")), CODES)
        self.assertEqual(out, {"DE": ["110", "112"], "FR": ["15"]})
        self.assertEqual(warn, [])

    def test_one_bad_emergency_value_drops_the_whole_country_with_a_warning_line(self):
        out, warn = s.wd_emergency(rows(("DE", "112"), ("DE", "call the police"), ("FR", "15")), CODES)
        self.assertEqual(out, {"FR": ["15"]})
        self.assertEqual(len(warn), 1)
        self.assertTrue(warn[0].startswith("WARNING: emergency number for DE"))

    def test_plug_items_map_to_letters_and_an_unmapped_item_drops_the_country(self):
        out, warn = s.wd_plugs(rows(("DE", "Q1378312"), ("DE", "Q1123613"), ("CH", "Q1378312"), ("CH", "Q1653438"),
                                    ("FR", "Q60740126"), ("FR", "Q1528507")), CODES)
        self.assertEqual(out, {"DE": ["C", "F"], "FR": ["G"]})
        self.assertEqual(len(warn), 1)
        self.assertIn("CH", warn[0])

    def test_driving_side_needs_exactly_one_of_left_or_right(self):
        out, warn = s.wd_driving(rows(("DE", "Q14565199"), ("BS", "Q11920728"), ("FR", "Q14565199"), ("FR", "Q11920728"),
                                      ("CH", "Q42")), CODES)
        self.assertEqual(out, {"DE": "right", "BS": "left"})
        self.assertEqual(len(warn), 2)

    def test_calling_codes_are_normalised_then_held_to_the_pattern(self):
        out, warn = s.wd_calling(rows(("DE", "49"), ("BS", "+1-242"), ("FR", "33"), ("PA", "+507 1234567")), CODES)
        self.assertEqual(out, {"DE": ["+49"], "BS": ["+1242"], "FR": ["+33"]})
        self.assertEqual(len(warn), 1)
        self.assertIn("PA", warn[0])

    def test_every_warning_line_has_the_prefix_the_auto_merge_hold_reads(self):
        _, w1 = s.wd_emergency(rows(("DE", "x")), CODES)
        _, w2 = s.wd_plugs(rows(("DE", "Q1")), CODES)
        _, w3 = s.wd_driving(rows(("DE", "Q1")), CODES)
        _, w4 = s.wd_calling(rows(("DE", "x")), CODES)
        self.assertTrue(all(l.startswith("WARNING:") for l in w1 + w2 + w3 + w4))

    def test_plug_table_only_holds_letters_a_to_o(self):
        self.assertTrue(set(s.PLUG_QIDS.values()) <= s.PLUG_LETTERS)


class HolidayTests(unittest.TestCase):
    def test_english_names_when_the_library_has_them_and_the_year_is_kept(self):
        out = s.holiday_lists({"DE"}, [2026, 2027], FakeHolidays)
        self.assertEqual(out["DE"], {"lang": "en_US", "years": {"2026": [["01-01", "New Year's Day"]], "2027": [["01-01", "New Year's Day"]]}})

    def test_default_language_is_named_when_there_is_no_english(self):
        self.assertEqual(s.holiday_lists({"FR"}, [2026, 2027], FakeHolidays)["FR"]["lang"], "fr")

    def test_unsupported_and_empty_countries_are_left_out(self):
        self.assertEqual(s.holiday_lists({"XX", "EMPTY"}, [2026, 2027], FakeHolidays), {})

    @unittest.skipUnless(__import__("importlib").util.find_spec("holidays"), "python-holidays not installed")
    def test_the_real_library_gives_a_fixed_date_for_us_independence_day(self):
        import holidays
        out = s.holiday_lists({"US"}, [2026, 2027], holidays)
        self.assertIn(["07-04", "Independence Day"], out["US"]["years"]["2026"])


if __name__ == "__main__":
    unittest.main()
