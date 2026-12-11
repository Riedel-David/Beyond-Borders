import hashlib
import json
import os
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import build_vaccines  # noqa: E402
import data_pr  # noqa: E402
import gate  # noqa: E402
import mapping  # noqa: E402
import sources  # noqa: E402

FX = Path(__file__).resolve().parent / "fixtures"


def fixture(name):
    return (FX / f"{name}.html").read_text(encoding="utf-8")


def index_html(slugs):
    return "<html><body>" + "".join(
        f'<a href="https://travelhealthpro.org.uk/countries/{s}">{s.replace("-", " ").title()}</a>' for s in slugs) + \
        '<a href="https://travelhealthpro.org.uk/countries">All</a><a href="https://example.com/countries/x">x</a></body></html>'


def write_cache(cache, pages, robots="User-agent: *\nAllow: /\n"):
    """Pre-fill a Fetcher cache directory the way Fetcher itself keys it, so no test touches the network."""
    def put(url, text):
        (Path(cache) / hashlib.sha1(url.encode()).hexdigest()).write_bytes(text.encode("utf-8"))
    put(sources.ROBOTS, robots)
    put(sources.INDEX, index_html(pages))
    for slug, html in pages.items():
        put(sources.page_url(slug), html)


class ParseTest(unittest.TestCase):
    def test_a_page_with_all_tiers_yields_every_tier_and_heading(self):
        p = sources.parse_page(fixture("full"))
        self.assertEqual(p["tiers"], ["all", "req", "most", "some"])
        self.assertEqual(p["headings"]["most"], ["Hepatitis A", "Tetanus"])
        self.assertEqual(p["headings"]["some"], ["Rabies", "Yellow fever", "Dengue", "Typhoid"])

    def test_headings_inside_accordion_bodies_and_after_the_section_are_not_diseases(self):
        p = sources.parse_page(fixture("full"))
        self.assertNotIn("Rabies", p["headings"]["most"])
        self.assertEqual(p["ended_by"], "Malaria")
        self.assertEqual(sum(len(v) for v in p["headings"].values()), 2 + 4 + 1)  # the Malaria-section h4 is not counted

    def test_the_all_travellers_tier_is_parsed_but_kept_apart(self):
        p = sources.parse_page(fixture("full"))
        self.assertEqual(p["headings"]["all"], ["Current routine UK vaccination schedule"])

    def test_a_commented_out_heading_does_not_open_the_section(self):
        p = sources.parse_page('<!--<h2>Vaccine Recommendations</h2>--><h2>Most travellers</h2><h4 class="accordion-button">Typhoid</h4>')
        self.assertEqual(p["tiers"], [])

    def test_a_page_with_a_missing_tier_lists_only_the_tiers_it_has(self):
        p = sources.parse_page(fixture("missing_tier"))
        self.assertEqual(p["tiers"], ["all", "most"])

    def test_a_page_without_the_section_has_no_tiers(self):
        self.assertEqual(sources.parse_page(fixture("none"))["tiers"], [])

    def test_the_index_yields_one_entry_per_country_slug_and_ignores_other_links(self):
        idx = sources.parse_index(index_html(["thailand", "south-korea"]))
        self.assertEqual(sorted(idx), ["south-korea", "thailand"])


class ClassifyTest(unittest.TestCase):
    def test_the_full_page_maps_to_ids_and_certificate_prose_to_yellow_fever(self):
        ids, regional, dropped = build_vaccines.classify_page(sources.parse_page(fixture("full")))
        self.assertEqual(ids["req"], ["YELLOW_FEVER"])
        self.assertEqual(ids["most"], ["HEPATITIS_A", "TETANUS_DIPHTHERIA_PERTUSSIS"])
        self.assertEqual(ids["some"], ["DENGUE", "RABIES", "TYPHOID", "YELLOW_FEVER"])
        self.assertEqual(dropped, [])

    def test_an_unknown_heading_is_dropped_and_reported_never_guessed(self):
        ids, _, dropped = build_vaccines.classify_page(sources.parse_page(fixture("unknown")))
        self.assertEqual(ids["some"], ["RABIES"])  # the bat lyssavirus qualifier is the same vaccine
        self.assertEqual([(t, h) for t, h, _ in dropped], [("some", "Quokka fever"), ("some", "Malaria (tablets)")])

    def test_regional_wording_in_a_listed_disease_sets_the_flag(self):
        _, regional, _ = build_vaccines.classify_page(sources.parse_page(fixture("regional")))
        self.assertTrue(regional)

    def test_a_page_without_such_wording_is_not_regional(self):
        _, regional, _ = build_vaccines.classify_page(sources.parse_page(fixture("missing_tier")))
        self.assertFalse(regional)

    def test_parts_of_the_world_is_not_regional(self):
        self.assertFalse(sources.is_regional("In some parts of the world, bats are a source of infection."))
        self.assertTrue(sources.is_regional("There is a risk in parts of Kenya."))
        self.assertTrue(sources.is_regional("Risk exists in some areas of this country."))

    def test_certificate_prose_counts_only_sentences_that_state_a_requirement(self):
        t = ("There are no certificate requirements under International Health Regulations. There is a risk of yellow fever "
             "transmission in parts of Brazil. There are currently no polio vaccine requirements for Syria.")
        self.assertEqual(mapping.ids_in_prose(t), set())
        t2 = "There is no risk of polio in this country. However, proof of polio vaccination may be necessary for some travellers."
        self.assertEqual(mapping.ids_in_prose(t2), {"POLIO"})


class MappingTest(unittest.TestCase):
    def test_the_table_is_consistent_and_inside_the_closed_list(self):
        mapping.check_table()

    def test_a_heading_mapped_to_two_ids_fails_closed(self):
        old = mapping.DISEASES
        mapping.DISEASES = old + (("rabies", "POLIO"),)
        try:
            with self.assertRaises(mapping.MappingError):
                mapping.check_table()
        finally:
            mapping.DISEASES = old

    def test_a_qualifier_in_brackets_does_not_change_the_disease(self):
        self.assertEqual(mapping.map_heading("Hepatitis A (Guam)")[0], "HEPATITIS_A")
        self.assertEqual(mapping.map_heading("Tuberculosis (BCG)")[0], "TUBERCULOSIS")
        self.assertIsNone(mapping.map_heading("Altitude illness")[0])

    def test_pages_match_by_folded_name_and_alias_and_conflicts_fail(self):
        places = [{"code": "CI", "name": "Côte d'Ivoire"}, {"code": "TR", "name": "Türkiye"}, {"code": "TH", "name": "Thailand"}]
        idx = {"cote-divoire": ["Côte d'Ivoire"], "turkey": ["Turkey"], "thailand": ["Thailand"], "bali": ["Bali"]}
        out, unmatched = mapping.match_pages(places, idx)
        self.assertEqual(out, {"cote-divoire": ["CI"], "turkey": ["TR"], "thailand": ["TH"]})
        self.assertEqual(unmatched, ["bali"])
        with self.assertRaises(mapping.MappingError):
            mapping.match_pages(places, {"thailand": ["Thailand"], "siam": ["Thailand"]})


class GateTest(unittest.TestCase):
    def doc(self, **places):
        return {"places": {cc: {"req": r, "most": [], "some": [], "regional": False, "url": "https://x/" + cc} for cc, r in places.items()}}

    def test_no_previous_file_holds(self):
        self.assertTrue(gate.check(None, self.doc(TH=[]))[0].startswith("WARNING: gate:"))

    def test_a_changed_req_list_holds(self):
        self.assertTrue(gate.check(self.doc(TH=[]), self.doc(TH=["YELLOW_FEVER"])))

    def test_an_unchanged_file_passes(self):
        self.assertEqual(gate.check(self.doc(TH=["POLIO"]), self.doc(TH=["POLIO"])), [])

    def test_more_than_25_changed_countries_hold_even_when_req_is_stable(self):
        old = self.doc(**{f"C{i:02d}": [] for i in range(40)})
        new = json.loads(json.dumps(old))
        for i in range(26):
            new["places"][f"C{i:02d}"]["some"] = ["DENGUE"]
        self.assertEqual(len(gate.check(old, new)), 1)
        new["places"]["C25"]["some"] = []
        new["places"]["C00"]["some"] = []
        self.assertEqual(gate.check(old, new), [])


class DataPrTest(unittest.TestCase):
    def test_only_real_changes_count_and_the_rows_are_described(self):
        a = {"places": {"TH": {"req": [], "most": ["TYPHOID"], "some": [], "regional": False, "url": "u"}}, "generatedAt": "2099-01-01T00:00:00Z", "asOf": "x"}
        b = json.loads(json.dumps(a))
        b["asOf"] = "y"
        self.assertFalse(data_pr.changed(a, b))
        b["places"]["TH"]["some"] = ["DENGUE"]
        self.assertTrue(data_pr.changed(a, b))
        self.assertIn("TH: req=- most=TYPHOID some=- -> req=- most=TYPHOID some=DENGUE", data_pr.body(a, b))


class BuildTest(unittest.TestCase):
    N = 205

    def setup_tree(self, tmp, pages=None, robots=None):
        cache = Path(tmp) / "cache"
        cache.mkdir()
        slugs = pages or {f"country-{i}": fixture("full") for i in range(self.N)}
        kw = {} if robots is None else {"robots": robots}
        write_cache(cache, slugs, **kw)
        places = Path(tmp) / "places.json"
        places.write_text(json.dumps([{"code": f"C{i:03d}", "name": f"Country {i}"} for i in range(self.N)]), encoding="utf-8")
        return cache, places

    def run_main(self, tmp, cache, places, *extra):
        out = Path(tmp) / "vaccines.json"
        rc = build_vaccines.main(["--cache", str(cache), "--places", str(places), "--out", str(out), "--today", "2026-12-11",
                                  "--hold-out", str(Path(tmp) / "hold.txt"), *extra])
        return rc, out

    def test_a_first_build_writes_ids_only_and_holds_for_review(self):
        with tempfile.TemporaryDirectory() as tmp:
            cache, places = self.setup_tree(tmp)
            rc, out = self.run_main(tmp, cache, places)
            self.assertEqual(rc, 3)
            doc = json.loads(out.read_text(encoding="utf-8"))
            e = doc["places"]["C000"]
            self.assertEqual(sorted(e), ["most", "regional", "req", "some", "url"])
            self.assertEqual(e["req"], ["YELLOW_FEVER"])
            self.assertTrue(e["regional"])
            self.assertEqual(e["url"], "https://travelhealthpro.org.uk/countries/country-0")
            self.assertEqual(doc["source"]["licence"], "Open Government Licence v3.0")
            self.assertEqual(len(doc["places"]), self.N)
            self.assertTrue((Path(tmp) / "hold.txt").exists())
            self.assertFalse((Path(tmp) / "vaccines.json.tmp").exists())
            self.assertNotIn("Risk exists", out.read_text(encoding="utf-8"))  # no site prose

    def test_a_rerun_against_its_own_output_passes_the_gate(self):
        with tempfile.TemporaryDirectory() as tmp:
            cache, places = self.setup_tree(tmp)
            self.run_main(tmp, cache, places)
            rc, _ = self.run_main(tmp, cache, places)
            self.assertEqual(rc, 0)

    def test_fewer_than_200_pages_fails_closed_and_writes_nothing(self):
        with tempfile.TemporaryDirectory() as tmp:
            cache, places = self.setup_tree(tmp, {f"country-{i}": fixture("full") for i in range(150)})
            rc, out = self.run_main(tmp, cache, places)
            self.assertEqual(rc, 1)
            self.assertFalse(out.exists())

    def test_more_than_ten_percent_of_pages_without_tiers_fails_closed(self):
        with tempfile.TemporaryDirectory() as tmp:
            pages = {f"country-{i}": fixture("full" if i >= 30 else "none") for i in range(self.N)}
            cache, places = self.setup_tree(tmp, pages)
            rc, out = self.run_main(tmp, cache, places)
            self.assertEqual(rc, 1)
            self.assertFalse(out.exists())

    def test_coverage_below_80_percent_of_the_previous_file_fails_closed(self):
        with tempfile.TemporaryDirectory() as tmp:
            cache, places = self.setup_tree(tmp)
            prev = Path(tmp) / "prev.json"
            prev.write_text(json.dumps({"places": {f"X{i}": {"req": []} for i in range(self.N * 2)}}), encoding="utf-8")
            rc, out = self.run_main(tmp, cache, places, "--previous", str(prev))
            self.assertEqual(rc, 1)
            self.assertFalse(out.exists())

    def test_robots_txt_that_disallows_the_pages_fails_closed(self):
        with tempfile.TemporaryDirectory() as tmp:
            cache, places = self.setup_tree(tmp, robots="User-agent: *\nDisallow: /countries/\n")
            rc, out = self.run_main(tmp, cache, places)
            self.assertEqual(rc, 1)
            self.assertFalse(out.exists())

    def test_a_page_with_only_the_all_tier_stays_absent_rather_than_empty(self):
        with tempfile.TemporaryDirectory() as tmp:
            pages = {f"country-{i}": fixture("full") for i in range(self.N)}
            pages["country-7"] = fixture("only_all")
            cache, places = self.setup_tree(tmp, pages)
            _, out = self.run_main(tmp, cache, places)
            self.assertNotIn("C007", json.loads(out.read_text(encoding="utf-8"))["places"])

    def test_the_fetcher_refuses_plain_http(self):
        with self.assertRaises(sources.FetchError):
            sources.Fetcher().get("http://travelhealthpro.org.uk/countries")


if __name__ == "__main__":
    unittest.main()
