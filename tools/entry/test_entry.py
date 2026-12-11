"""Offline tests for tools/entry: rules, link-check folding, gate, data PR diff and an end-to-end build on a fake fetcher.
Run: python3 -m unittest discover -s tools/entry -p 'test_*.py'"""
import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import build_entry  # noqa: E402
import data_pr  # noqa: E402
import gate  # noqa: E402
import linkcheck  # noqa: E402
import rules  # noqa: E402
import sources  # noqa: E402


def L(src, url, text=""):
    return (src, url, text)


class RulesTest(unittest.TestCase):
    def test_normalize_rejects_ip_hosts_userinfo_ports_and_long_urls(self):
        for bad in ("https://10.0.0.1/visa", "https://[::1]/x", "https://u:p@evisa.gov.xx/", "https://evisa.gov.xx:8443/",
                    "ftp://evisa.gov.xx/", "https://evisa.gov.xx/" + "a" * 200, "https://localhost/"):
            self.assertIsNone(rules.normalize_url(bad), bad)

    def test_normalize_upgrades_http_and_strips_query_and_fragment(self):
        self.assertEqual("https://evisa.gov.tr/en/", rules.normalize_url("http://EVISA.gov.tr/en/?utm=1#top"))

    def test_own_government_needs_the_destinations_own_suffix(self):
        self.assertTrue(rules.is_own_government("etakenya.go.ke", "KE"))
        self.assertTrue(rules.is_own_government("www.evisa.gouv.dj", "DJ"))
        self.assertFalse(rules.is_own_government("mofa.go.jp", "KE"))
        self.assertFalse(rules.is_own_government("evisa-agent.com", "KE"))
        self.assertTrue(rules.is_own_government("esta.cbp.dhs.gov", "US"))
        self.assertFalse(rules.is_own_government("gov.uk", "GB"), "a bare gov.uk is shared by every page")
        self.assertFalse(rules.is_own_government("www.gov.br", "BR"))
        self.assertIsNone(rules.select("XX", [L("fcdo", "https://moi.gov.xx/visa"), L("wikipedia", "https://moi.gov.xx/visa")]),
                          "a ministry page that mentions visas is not a portal")

    def test_agents_and_embassies_never_pass(self):
        links = [L("fcdo", "https://www.vietnam-visa.com/"), L("fcdo", "https://embassy.visa.gov.vn/x"),
                 L("wikipedia", "https://embassy.visa.gov.vn/x")]
        self.assertIsNone(rules.select("VN", links))

    def test_two_sources_agreeing_publish_even_without_a_portal_name(self):
        links = [L("fcdo", "https://arrivalcard.gov.xx/", "arrival card"), L("wikipedia", "http://arrivalcard.gov.xx/x")]
        sel = rules.select("XX", links)
        self.assertEqual(("https://arrivalcard.gov.xx/", ["fcdo", "wikipedia"]), (sel["url"], sel["sources"]))

    def test_one_source_publishes_only_a_portal_named_host(self):
        self.assertIsNone(rules.select("XX", [L("fcdo", "https://arrivalcard.gov.xx/")]))
        self.assertEqual("https://www.evisa.gov.tr/", rules.select("TR", [L("wikipedia", "https://www.evisa.gov.tr/en/info/x")])["url"],
                         "a portal host is published as its root")
        self.assertEqual("https://www.thaievisa.go.th/", rules.select("TH", [L("wikipedia", "https://www.thaievisa.go.th/")])["url"])

    def test_agreement_beats_a_single_portal_named_host(self):
        links = [L("fcdo", "https://apply.immigration.gov.xx/arrival"), L("wikipedia", "https://apply.immigration.gov.xx/"),
                 L("fcdo", "https://evisa.gov.xx/")]
        self.assertEqual("apply.immigration.gov.xx", rules.select("XX", links)["host"])

    def test_an_immigration_department_alone_is_not_an_application_portal(self):
        both = [L("fcdo", "https://immigration.gov.xx/", "Immigration department"), L("wikipedia", "https://immigration.gov.xx/work-visa/")]
        self.assertIsNone(rules.select("XX", both), "two sources agree, but neither is strong evidence")

    def test_scheme_allow_list_passes_a_shared_host_by_path_only(self):
        gb = [L("wikidata", "https://www.gov.uk/eta"), L("fcdo", "https://www.gov.uk/eta")]
        self.assertEqual("https://www.gov.uk/eta", rules.select("GB", gb)["url"])
        self.assertIsNone(rules.select("GB", [L("fcdo", "https://www.gov.uk/foreign-travel-advice"),
                                              L("wikipedia", "https://www.gov.uk/foreign-travel-advice")]))
        self.assertIsNone(rules.select("DE", gb), "the UK scheme is not Germany's")

    def test_wikidata_homepage_is_the_url_when_it_is_in_the_group(self):
        links = [L("fcdo", "https://www.migraciones.gov.ar/ave/index.php?x=1"), L("wikidata", "https://www.migraciones.gov.ar/ave/")]
        self.assertEqual("https://www.migraciones.gov.ar/ave/", rules.select("AR", links)["url"])

    def test_names_match_through_parentheses_and_articles(self):
        places = [{"code": "LC", "name": "Saint Lucia"}, {"code": "TR", "name": "Türkiye"}, {"code": "MM", "name": "Myanmar"}, {"code": "GM", "name": "Gambia"}, {"code": "CZ", "name": "Czechia"}]
        got = rules.match_names(places, [("myanmar", "Myanmar (Burma)", []), ("the-gambia", "The Gambia", []),
                                         ("czech", "Czech Republic", ["Czechia"]), ("nowhere", "Nowhere", []),
                                         ("st-lucia", "St Lucia", []), ("turkey", "Turkey", [])])
        self.assertEqual({"myanmar": "MM", "the-gambia": "GM", "czech": "CZ", "st-lucia": "LC", "turkey": "TR"}, got)


class LinkCheckTest(unittest.TestCase):
    E = {"url": "https://evisa.gov.xx/", "host": "evisa.gov.xx", "sources": ["fcdo"]}

    def run_apply(self, result, prev):
        return linkcheck.apply({"XX": dict(self.E)}, {"XX": prev} if prev else {}, {"XX": result}, "2026-12-11")[0]

    def test_ok_stamps_the_check_date_and_clears_failures(self):
        out = self.run_apply("ok", {**self.E, "checkedAt": "2026-11-01", "failures": 1})
        self.assertEqual(("2026-12-11", None), (out["XX"]["checkedAt"], out["XX"].get("failures")))

    def test_unknown_keeps_what_was_fine_and_never_publishes_a_new_link(self):
        prev = {**self.E, "checkedAt": "2026-11-01"}
        self.assertEqual("2026-11-01", self.run_apply("unknown", prev)["XX"]["checkedAt"])
        self.assertEqual({}, self.run_apply("unknown", None))

    def test_gone_is_dropped_on_the_second_failure_in_a_row(self):
        first = self.run_apply("gone", {**self.E, "checkedAt": "2026-11-01"})
        self.assertEqual(1, first["XX"]["failures"])
        self.assertEqual({}, self.run_apply("gone", first["XX"]))

    def test_a_new_link_that_is_gone_is_not_published(self):
        self.assertEqual({}, self.run_apply("gone", None))


class GateTest(unittest.TestCase):
    @staticmethod
    def doc(**kw):
        return {"places": {cc: {"url": u} for cc, u in kw.items()}}

    def test_first_publication_is_held(self):
        self.assertTrue(gate.check(None, self.doc(AA="https://evisa.gov.aa/")))

    def test_identical_and_small_changes_pass(self):
        prev = self.doc(AA="https://evisa.gov.aa/", BB="https://eta.gov.bb/")
        self.assertEqual([], gate.check(prev, self.doc(AA="https://evisa.gov.aa/new", BB="https://eta.gov.bb/")))

    def test_more_than_ten_changed_destinations_hold(self):
        new = self.doc(**{f"A{i}": f"https://evisa.gov.a{i}/" for i in range(11)})
        self.assertTrue(any("11 destinations" in w for w in gate.check(self.doc(), new)))

    def test_a_replaced_host_holds_but_www_is_the_same_host(self):
        prev = self.doc(AA="https://www.evisa.gov.aa/")
        self.assertEqual([], gate.check(prev, self.doc(AA="https://evisa.gov.aa/x")))
        self.assertTrue(any("another host" in w for w in gate.check(prev, self.doc(AA="https://eta.gov.aa/"))))


class DataPrTest(unittest.TestCase):
    def test_check_dates_are_not_a_change_but_a_stale_file_is(self):
        old = {"generatedAt": "2026-12-01T00:00:00Z", "places": {"AA": {"url": "u", "checkedAt": "1", "asOf": "1"}}}
        new = {"generatedAt": "2026-12-11T00:00:00Z", "places": {"AA": {"url": "u", "checkedAt": "2", "asOf": "2"}}}
        self.assertFalse(data_pr.changed(old, new))
        old["generatedAt"] = "2026-01-01T00:00:00Z"
        self.assertTrue(data_pr.changed(old, new))

    def test_body_lists_changed_rows_and_the_count_line(self):
        old = {"places": {"AA": {"url": "u1"}}}
        new = {"places": {"AA": {"url": "u2"}, "BB": {"url": "u3"}}}
        self.assertEqual("AA: u1 -> u2\nBB: (none) -> u3\n2 changed row(s).", data_pr.body(old, new))


class FakeFetcher:
    def __init__(self, fcdo_pages, wiki, titles, schemes):
        self.fcdo_pages, self.wiki, self.titles, self.schemes = fcdo_pages, wiki, titles, schemes

    def get(self, url, params=None, accept=None, tries=4):
        if url == sources.FCDO:
            kids = [{"details": {"country": {"slug": s, "name": n, "synonyms": []}}} for s, n, _ in self.fcdo_pages]
            return json.dumps({"links": {"children": kids}}).encode()
        if url.startswith(sources.FCDO + "/"):
            slug = url.rsplit("/", 1)[1]
            body = next(b for s, _, b in self.fcdo_pages if s == slug)
            return json.dumps({"public_updated_at": "2026-10-12T10:20:34+01:00",
                               "details": {"parts": [{"slug": "entry-requirements", "body": body}]}}).encode()
        if url == sources.WIKI:
            return json.dumps({"parse": {"externallinks": self.wiki.get(params["page"], [])}}).encode()
        q = params["query"]
        rows = self.schemes if "P856" in q else self.titles
        return json.dumps({"results": {"bindings": [{k: {"value": v} for k, v in r.items()} for r in rows]}}).encode()


class BuildTest(unittest.TestCase):
    def setUp(self):
        n = 160
        self.places = [{"code": f"A{i:02d}", "name": f"Land{i:03d}"} for i in range(n)]
        self.fcdo = [(f"land{i:03d}", f"Land{i:03d}", "") for i in range(n)]
        self.fcdo = [(s, nm, f'<a href="https://evisa.gov.a{i:02d}/">Apply for an e-visa</a> <a href="https://x.com/">x</a>')
                     for i, (s, nm, _) in enumerate(self.fcdo)]
        self.wiki = {f"Visa policy of Land{i:03d}": ["https://evisa.gov.a%02d/en" % i] for i in range(n)}
        self.orig_mins = (build_entry.MIN_FCDO_PAGES, build_entry.MIN_WIKI_PAGES_WITH_LINKS)

    def fetcher(self):
        return FakeFetcher(self.fcdo, self.wiki, [], [])

    def test_end_to_end_publishes_agreeing_portals_with_the_fcdo_date(self):
        doc, warns = build_entry.build(self.places, self.fetcher(), None, "2026-12-11", check=lambda u: "ok", log=lambda *_: None)
        e = doc["places"]["A05"]
        self.assertEqual(160, len(doc["places"]))
        self.assertEqual(("https://evisa.gov.a05/", ["fcdo", "wikipedia"], "2026-10-12", "2026-12-11"),
                         (e["url"], e["sources"], e["asOf"], e["checkedAt"]))

    def test_an_unreadable_fcdo_source_fails_closed(self):
        self.fcdo = self.fcdo[:20]
        with self.assertRaises(sources.FetchError):
            build_entry.build(self.places, self.fetcher(), None, "2026-12-11", check=lambda u: "ok", log=lambda *_: None)

    def test_sanity_catches_a_coverage_collapse_and_a_bad_url(self):
        prev = {"places": {f"A{i:02d}": {"url": "https://evisa.gov.a/"} for i in range(20)}}
        self.assertTrue(build_entry.sanity({"places": {"A00": {"url": "https://evisa.gov.a/"}}}, prev))
        self.assertTrue(build_entry.sanity({"places": {"A00": {"url": "http://evisa.gov.a/"}}}, None))
        self.assertFalse(build_entry.sanity({"places": {"A00": {"url": "https://evisa.gov.aa/"}}}, None))

    def test_main_writes_atomically_and_exits_3_on_first_publication(self):
        with tempfile.TemporaryDirectory() as d:
            pl = Path(d, "places.json")
            pl.write_text(json.dumps(self.places))
            out, hold = Path(d, "entry.json"), Path(d, "hold.txt")
            orig = sources.Fetcher
            sources.Fetcher = lambda cache=None: self.fetcher()
            try:
                rc = build_entry.main(["--places", str(pl), "--out", str(out), "--hold-out", str(hold), "--no-check"])
            finally:
                sources.Fetcher = orig
            self.assertEqual(3, rc)
            self.assertTrue(hold.exists())
            self.assertEqual(160, len(json.loads(out.read_text())["places"]))
            self.assertFalse(Path(d, "entry.json.tmp").exists())


if __name__ == "__main__":
    unittest.main()
