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
import validity  # noqa: E402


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


def H(text):
    return f'<h2 id="entry-requirements">Entry requirements</h2><p>x</p><h2 id="passport-validity-requirements">Passport validity requirements</h2>{text}<h2 id="dual-nationals">Dual nationals</h2><p>Carry a valid British passport for 6 months.</p>'


THAILAND = H("<p>To enter Thailand, your passport must have an \u2018expiry date\u2019 at least 6 months after the date you arrive and have at least 1 blank page.</p>")
SOUTH_AFRICA = H("<p>Your passport must have an \u2018expiry date\u2019 at least 30 days after the date you leave South Africa and have at least 2 blank pages.\xa0</p>")
FRANCE = H('<p>France follows <a href="https://europa.eu/x">Schengen area rules</a>. Your passport must:</p><ul><li><p>have a \u2018date of issue\u2019 less than 10 years before the date you arrive \u2013 if you renewed your passport before 1 October 2018, it might be invalid</p></li>'
           '<li><p>have an \u2018expiry date\u2019 at least 3 months after the date you plan to leave the Schengen area (the expiry date does not need to be within 10 years of the date of issue)</p></li></ul>')


class ValidityTest(unittest.TestCase):
    def test_the_real_fcdo_sentences_read_as_amount_unit_and_anchor(self):
        self.assertEqual({"n": 6, "u": "m", "f": "a"}, validity.extract(THAILAND))
        self.assertEqual({"n": 30, "u": "d", "f": "l"}, validity.extract(SOUTH_AFRICA))
        self.assertEqual({"n": 3, "u": "m", "f": "l"}, validity.extract(FRANCE), "the 10-year issue-date rule is not modelled")

    def test_variants_day_enter_depart_and_number_words(self):
        self.assertEqual({"n": 3, "u": "m", "f": "l"}, validity.extract(H("<p>Your passport must have an 'expiry date' at least three months after the day you plan to leave Albania.</p>")))
        self.assertEqual({"n": 1, "u": "d", "f": "l"}, validity.extract(H("<p>Your passport must have an 'expiry date' at least 1 day after the day you plan to leave Costa Rica.</p>")))
        self.assertEqual({"n": 6, "u": "m", "f": "a"}, validity.extract(H("<p>Your passport must be valid for at least 6 months from the date you enter Cambodia.</p>")))
        self.assertEqual({"n": 6, "u": "m", "f": "a"}, validity.extract(H("<p>Your passport must have an \u2018expiry date\u2019 6 months after the date you arrive.</p>")))
        self.assertEqual({"n": 90, "u": "d", "f": "l"}, validity.extract(H("<p>Your passport must have an 'expiry date' at least 90 days after the date you depart.</p>")))

    def test_no_heading_means_no_answer_even_if_the_sentence_is_elsewhere(self):
        self.assertIsNone(validity.extract("<h2>Visas</h2><p>Your passport must have an 'expiry date' at least 6 months after the date you arrive.</p>"))
        self.assertIsNone(validity.extract(""))
        self.assertIsNone(validity.extract(None))

    def test_two_different_figures_are_ambiguous(self):
        self.assertIsNone(validity.extract(H("<p>Your passport must have an 'expiry date' at least 6 months after the date you arrive and 3 months after your planned departure date.</p>")))
        self.assertIsNone(validity.extract(H("<p>Visitors need at least 3 months after the date you plan to leave. If you live in Togo, your passport must be valid for 6 months from the date you arrive.</p>")))
        self.assertIsNone(validity.extract(H("<p>Your passport must have an 'expiry date' at least 3 months after the date you plan to leave. Many countries require at least 6 months validity.</p>")))

    def test_valid_for_the_stay_and_unanchored_wording_give_nothing(self):
        for t in ("Your passport must be valid for the whole stay.", "Your passport must be valid for the duration of your stay. No additional period of validity is needed.",
                  "Your passport must have an 'expiry date' more than 3 months after the date you arrive.",
                  "Your passport must have an 'expiry date' at least 6 months after the date of your visa application.",
                  "Your passport must have an 'expiry date' at least 6 months after the date you arrive, and you may stay 2 days."):
            self.assertIsNone(validity.extract(H(f"<p>{t}</p>")), t)

    def test_the_text_after_the_next_heading_is_ignored(self):
        self.assertIsNone(validity.extract(H("<p>Your passport must be valid for your stay.</p>")), "the 6 months in the next section")

    def test_absurd_amounts_are_refused(self):
        self.assertIsNone(validity.extract(H("<p>Your passport must have an 'expiry date' at least 40 months after the date you arrive.</p>")))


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

    @staticmethod
    def vdoc(n, **special):
        return {"places": {f"V{i:02d}": {"validity": {"n": 6, "u": "m", "f": "a"}} for i in range(n)} | {k: {"validity": v} for k, v in special.items()}}

    def test_a_drop_in_matched_validity_holds_but_a_small_one_does_not(self):
        self.assertEqual([], gate.check(self.vdoc(100), self.vdoc(92)))
        self.assertTrue(any("matched 70" in w for w in gate.check(self.vdoc(100), self.vdoc(70))))

    def test_validity_is_not_judged_before_there_is_a_base(self):
        self.assertEqual([], gate.check(self.doc(), self.vdoc(150)))
        self.assertEqual([], gate.check(self.vdoc(5), self.vdoc(0)))

    def test_many_changed_validity_figures_hold(self):
        new = self.vdoc(0)
        new["places"] = {cc: {"validity": {"n": 3, "u": "m", "f": "l"}} for cc in self.vdoc(30)["places"]}
        self.assertTrue(any("30 destinations changed their passport validity" in w for w in gate.check(self.vdoc(30), new)))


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

    def test_body_shows_validity_and_rows_without_a_portal(self):
        old = {"places": {"AA": {"url": "u1"}}}
        new = {"places": {"AA": {"url": "u1", "validity": {"n": 6, "u": "m", "f": "a"}}, "BB": {"validity": {"n": 30, "u": "d", "f": "l"}}}}
        self.assertEqual("AA: u1 -> u1 [validity 6m/a]\nBB: (none) -> (no portal) [validity 30d/l]\n2 changed row(s).", data_pr.body(old, new))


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

    def test_validity_is_published_per_destination_even_without_a_portal_and_kept_when_a_page_is_unreadable(self):
        self.fcdo[3] = (self.fcdo[3][0], self.fcdo[3][1], self.fcdo[3][2] + THAILAND)
        self.fcdo[4] = (self.fcdo[4][0], self.fcdo[4][1], "<p>no portal here</p>" + SOUTH_AFRICA)
        self.wiki["Visa policy of Land004"] = []
        doc, _ = build_entry.build(self.places, self.fetcher(), None, "2026-12-11", check=lambda u: "ok", log=lambda *_: None)
        self.assertEqual({"n": 6, "u": "m", "f": "a"}, doc["places"]["A03"]["validity"])
        self.assertEqual({"validity": {"n": 30, "u": "d", "f": "l"}}, doc["places"]["A04"])
        self.assertNotIn("validity", doc["places"]["A05"])
        self.assertEqual([], build_entry.sanity(doc, None))
        # next run: A03's page no longer matches (dropped), A04's page is unreadable (kept)
        self.fcdo[3] = (self.fcdo[3][0], self.fcdo[3][1], self.fcdo[3][2].replace("6 months", "valid"))
        real = sources.fcdo_entry_body

        def flaky(fetcher, slug):
            if slug == "land004":
                raise sources.FetchError("boom")
            return real(fetcher, slug)
        sources.fcdo_entry_body = flaky
        try:
            doc2, _ = build_entry.build(self.places, self.fetcher(), doc, "2026-12-12", check=lambda u: "ok", log=lambda *_: None)
        finally:
            sources.fcdo_entry_body = real
        self.assertNotIn("validity", doc2["places"]["A03"])
        self.assertEqual({"validity": {"n": 30, "u": "d", "f": "l"}}, doc2["places"]["A04"])

    def test_malformed_validity_without_a_portal_fails_sanity(self):
        self.assertTrue(build_entry.sanity({"places": {"AA": {"validity": {"n": "6", "u": "m", "f": "a"}}}}, None))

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
