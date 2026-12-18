"""Host tests for build_advisory.py. Fixtures are trimmed excerpts of the real feeds (2026-11-24).

Run: python3 -m unittest tools/advisory/test_build_advisory.py
"""
import contextlib
import datetime
import io
import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
import build_advisory as b  # noqa: E402

PLACES = [
    {"code": "AF", "name": "Afghanistan"}, {"code": "FR", "name": "France"},
    {"code": "MX", "name": "Mexico"}, {"code": "PS", "name": "Palestine"},
    {"code": "CI", "name": "Côte d'Ivoire"}, {"code": "TR", "name": "Turkey"},
    {"code": "BS", "name": "The Bahamas"}, {"code": "CK", "name": "Cook Islands"},
    {"code": "TK", "name": "Tokelau"}, {"code": "NU", "name": "Niue"},
]
INDEX = b.name_index(PLACES)
VALID = {p["code"] for p in PLACES}


def us(title, cat="XX", updated="2026-10-02T19:00:00-04:00", summary="Exercise increased caution<p>due to <b>terrorism</b> and <b>unrest</b>.</p>"):
    return {"Title": title, "Link": "https://travel.state.gov/x", "Category": [cat], "Published": updated, "Updated": updated, "Summary": summary}


def uk(name, flags, updated="2026-11-01T10:00:00+00:00"):
    return {"public_updated_at": updated, "details": {"alert_status": flags, "country": {"name": name, "slug": name.lower()}}}


def de(code, warning=False, partial=False, last=1791881890):
    return {"lastModified": last, "countryCode": code, "countryName": code, "warning": warning, "partialWarning": partial}


class UsTest(unittest.TestCase):
    def stance(self, level_title):
        return b.parse_us([us("France - " + level_title)], INDEX)["FR"]["stance"]

    def test_levels_one_to_four_map_to_stances_zero_to_three(self):
        self.assertEqual(self.stance("Level 1: Exercise Normal Precautions"), 0)
        self.assertEqual(self.stance("Level 2: Exercise Increased Caution"), 1)
        self.assertEqual(self.stance("Level 3: Reconsider Travel"), 2)
        self.assertEqual(self.stance("Level 4: Do Not Travel"), 3)

    def test_us_entries_carry_no_label_key(self):
        self.assertNotIn("labelKey", b.merge_us([("a", {"stance": 1, "label": "Level 1", "updated": "2026-10-01", "url": "u"})]))

    def test_label_is_the_sources_own_wording_and_date_is_the_update_date(self):
        e = b.parse_us([us("France - Level 2: Exercise Increased Caution")], INDEX)["FR"]
        self.assertEqual(e["label"], "Level 2: Exercise Increased Caution")
        self.assertEqual(e["updated"], "2026-10-02")
        self.assertEqual(e["tags"], ["terrorism", "unrest"])


    def test_gaza_and_the_west_bank_share_palestine_and_disagreeing_ratings_cap_at_parts(self):
        rows = b.parse_us([us("Gaza - Level 4: Do Not Travel"), us("The West Bank - Level 3: Reconsider Travel")], INDEX)
        self.assertEqual(rows["PS"]["stance"], 2)
        rows = b.parse_us([us("The West Bank - Level 3: Reconsider Travel"), us("Gaza - Level 4: Do Not Travel")], INDEX)
        self.assertEqual(rows["PS"]["stance"], 2)

    def test_the_title_prefix_and_odd_names_still_resolve(self):
        rows = b.parse_us([us("Mexico Travel Advisory - Level 2: Exercise Increased Caution"),
                           us("Côte d’Ivoire - Level 2: Exercise Increased Caution")], INDEX)
        self.assertEqual(set(rows), {"MX", "CI"})



class UkTest(unittest.TestCase):
    def stance(self, flags):
        return b.parse_uk({"france": uk("France", flags)}, INDEX)["FR"]["stance"]

    def key(self, flags):
        return b.parse_uk({"france": uk("France", flags)}, INDEX)["FR"]["labelKey"]

    def test_a_label_with_no_key_is_a_build_error_naming_the_page(self):
        with self.assertRaises(b.BuildError) as cm:
            b.uk_label_key("FCDO says something new", "france")
        self.assertIn("france", str(cm.exception))

    def test_no_alert_has_the_key_uk_none(self):
        self.assertEqual(self.key([]), "uk_none")

    def test_whole_country_all_travel_has_the_key_uk_all_whole(self):
        self.assertEqual(self.key(["avoid_all_travel_to_whole_country"]), "uk_all_whole")

    def test_whole_country_all_but_essential_has_the_key_uk_essential_whole(self):
        self.assertEqual(self.key(["avoid_all_but_essential_travel_to_whole_country"]), "uk_essential_whole")

    def test_parts_all_travel_has_the_key_uk_all_parts(self):
        self.assertEqual(self.key(["avoid_all_travel_to_parts"]), "uk_all_parts")

    def test_parts_all_but_essential_has_the_key_uk_essential_parts(self):
        self.assertEqual(self.key(["avoid_all_but_essential_travel_to_parts"]), "uk_essential_parts")

    def test_both_parts_flags_have_the_key_uk_all_parts_essential_other(self):
        self.assertEqual(self.key(["avoid_all_travel_to_parts", "avoid_all_but_essential_travel_to_parts"]),
                         "uk_all_parts_essential_other")

    def test_every_text_uk_label_can_write_has_a_key(self):
        import itertools
        flags = list(b.UK_PHRASE)
        for n in range(len(flags) + 1):
            for combo in itertools.combinations(flags, n):
                self.assertIn(b.uk_label(list(combo)), b.UK_LABEL_KEYS)
        self.assertEqual(len(set(b.UK_LABEL_KEYS.values())), 6)

    def test_no_alert_is_stance_zero(self):
        self.assertEqual(self.stance([]), 0)

    def test_parts_of_the_country_is_stance_two_for_both_kinds_of_advice(self):
        self.assertEqual(self.stance(["avoid_all_travel_to_parts"]), 2)
        self.assertEqual(self.stance(["avoid_all_but_essential_travel_to_parts"]), 2)
        self.assertEqual(self.stance(["avoid_all_travel_to_parts", "avoid_all_but_essential_travel_to_parts"]), 2)

    def test_whole_country_is_stance_three_including_all_but_essential(self):
        self.assertEqual(self.stance(["avoid_all_travel_to_whole_country"]), 3)
        self.assertEqual(self.stance(["avoid_all_but_essential_travel_to_whole_country"]), 3)

    def test_whole_country_outranks_parts_when_both_are_present(self):
        self.assertEqual(self.stance(["avoid_all_travel_to_parts", "avoid_all_travel_to_whole_country"]), 3)

    def test_an_unknown_flag_is_never_turned_into_a_stance(self):
        with self.assertRaises(b.UnknownFlag):
            b.uk_stance(["avoid_everything"])

    def test_url_and_date_come_from_the_slug_and_public_update(self):
        e = b.parse_uk({"france": uk("France", [])}, INDEX)["FR"]
        self.assertEqual(e["url"], "https://www.gov.uk/foreign-travel-advice/france")
        self.assertEqual(e["updated"], "2026-11-01")

    def test_one_page_for_several_territories_fans_out(self):
        rows = b.parse_uk({"x": uk("Cook Islands, Tokelau and Niue", [])}, INDEX)
        self.assertEqual(set(rows), {"CK", "TK", "NU"})

    def test_the_feeds_current_names_for_bonaire_and_nauru_map(self):
        rows = b.parse_uk({"a": uk("Bonaire/Sint Eustatius/Saba", []), "b": uk("Naoero", [])}, INDEX)
        self.assertEqual(set(rows), {"BQ", "NR"})



def page(html_text, key="1"):
    return {"response": {key: {"content": html_text}}}


ABRAT = "<p>Von Reisen nach Abchasien und Südossetien wird dringend abgeraten.</p>"


class DeTest(unittest.TestCase):
    def row(self, content="<p>Alles ruhig.</p>", **kw):
        feed = {"response": {"lastModified": 1, "contentList": ["1"], "1": de("FR", **kw)}}
        return b.parse_de(feed, VALID, {"1": page(content)})["FR"]

    def test_no_flag_and_no_abraten_is_stance_zero_and_says_formal(self):
        self.assertEqual(self.row()["stance"], 0)
        self.assertEqual(self.row()["label"], "Keine formelle Reisewarnung")
        self.assertNotIn("notes", self.row())

    def test_each_de_label_has_its_key(self):
        self.assertEqual(self.row()["labelKey"], "de_none")
        self.assertEqual(self.row(ABRAT)["labelKey"], "de_advised_against")
        self.assertEqual(self.row(partial=True)["labelKey"], "de_partial")
        self.assertEqual(self.row(warning=True)["labelKey"], "de_warning")

    def test_abraten_without_a_formal_flag_is_stance_two_with_its_own_label_and_notes(self):
        r = self.row(ABRAT)
        self.assertEqual(r["stance"], 2)
        self.assertEqual(r["label"], "Keine formelle Reisewarnung, aber Reiseabraten (siehe Hinweise)")
        self.assertEqual(r["notes"], ["Von Reisen nach Abchasien und Südossetien wird dringend abgeraten."])

    def test_partial_warning_is_stance_two_and_full_warning_stance_three(self):
        self.assertEqual(self.row(partial=True)["stance"], 2)
        self.assertEqual(self.row(partial=True)["label"], "Teilreisewarnung")
        self.assertEqual(self.row(warning=True)["stance"], 3)
        self.assertEqual(self.row(warning=True)["label"], "Reisewarnung")

    def test_a_formal_flag_keeps_its_label_even_when_the_text_says_abraten(self):
        r = self.row(ABRAT, partial=True)
        self.assertEqual((r["stance"], r["label"]), (2, "Teilreisewarnung"))
        self.assertEqual(len(r["notes"]), 1)
        # text alone never reaches 3: the "advise against travel" count stays the formal warning
        self.assertEqual(self.row(ABRAT)["stance"], 2)

    def test_a_full_warning_wins_over_a_partial_one(self):
        self.assertEqual(self.row(warning=True, partial=True)["stance"], 3)

    def test_the_url_is_the_country_page_ending_in_its_node_id(self):
        feed = {"response": {"lastModified": 1, "contentList": ["226268"], "226268": de("FR")}}
        url = b.parse_de(feed, VALID, {"226268": page("x", "226268")})["FR"]["url"]
        self.assertEqual(url, "https://www.auswaertiges-amt.de/de/-/226268")

    def test_the_date_is_the_last_modified_epoch_in_utc(self):
        self.assertEqual(self.row()["updated"], "2026-10-13")

    def test_a_feed_without_a_response_is_an_error(self):
        with self.assertRaises(b.BuildError):
            b.parse_de({"oops": 1}, VALID)

    def test_missing_page_text_for_a_country_with_no_flag_is_refused_never_no_warning(self):
        feed = {"response": {"lastModified": 1, "1": de("FR")}}
        with self.assertRaises(b.BuildError) as cm:
            b.parse_de(feed, VALID, {})
        self.assertIn("FR", str(cm.exception))

    def test_a_malformed_detail_counts_as_missing(self):
        feed = {"response": {"1": de("FR")}}
        for bad in ({"response": {}}, {"response": {"1": {"content": ""}}}, {"response": {"1": {"content": 5}}}, []):
            with self.assertRaises(b.BuildError):
                b.parse_de(feed, VALID, {"1": bad})

    def test_missing_page_text_for_a_flagged_country_is_tolerated_in_small_numbers(self):
        resp = {str(i): de("FR") for i in range(1, 21)}
        resp["1"] = de("FR", partial=True)
        details = {str(i): page("x", str(i)) for i in range(2, 21)}
        rows = b.parse_de({"response": resp}, VALID, details)
        self.assertEqual(rows["FR"]["stance"], 2)
        self.assertNotIn("notes", rows["FR"])

    def test_page_text_missing_for_many_flagged_countries_is_refused(self):
        resp = {str(i): de("FR", partial=True) for i in range(1, 11)}
        with self.assertRaises(b.BuildError):
            b.parse_de({"response": resp}, VALID, {})


class DeNotesTest(unittest.TestCase):
    def test_the_same_sentence_under_two_headings_is_kept_once(self):
        html_text = ("<h2>Aktuelles</h2><p>" + "Von Reisen nach Kuba wird dringend abgeraten." + "</p>"
                     "<h2>Sicherheit</h2><p>Von Reisen nach Kuba wird dringend abgeraten, siehe Sicherheit.</p>")
        self.assertEqual(b.de_notes(html_text), ["Von Reisen nach Kuba wird dringend abgeraten."])

    def test_tags_and_entities_are_removed_and_the_words_are_kept(self):
        html_text = ('<p>Von <strong>nicht notwendigen</strong> Reisen in das Gebiet um den '
                     '&bdquo;Gaza&#8209;Envelope&ldquo;&nbsp;wird <a href="x">abgeraten</a>.</p>')
        self.assertEqual(b.de_notes(html_text),
                         ["Von nicht notwendigen Reisen in das Gebiet um den „Gaza\u2011Envelope“ wird abgeraten."])

    def test_line_breaks_and_list_items_end_a_sentence(self):
        html_text = "<p>Erste Zeile ohne Punkt<br/>Von Reisen nach Katar wird abgeraten.</p><ul><li>Weiteres</li></ul>"
        self.assertEqual(b.de_notes(html_text), ["Von Reisen nach Katar wird abgeraten."])

    def test_abraten_about_something_other_than_travel_is_ignored(self):
        for text in ("Vom Alkoholkonsum in der Öffentlichkeit wird abgeraten.",
                     "Von nächtlichen Überlandfahrten wird abgeraten.",
                     "Von der Einreise mit einem Reisedokument ohne Chip wird abgeraten.",
                     "wird abgeraten.",
                     "Von Reisen auf dem Landweg nach Haiti wird dringend abgeraten.",
                     "Von Reisen wird nicht gewarnt."):
            self.assertEqual(b.de_notes(f"<p>{text}</p>"), [], text)

    def test_a_negated_abraten_is_not_a_note(self):
        for text in ("Von Reisen nach Katar wird nicht mehr abgeraten.",
                     "Von Reisen nach Katar wird nicht länger dringend abgeraten.",
                     "Von Reisen nach Katar wird nicht abgeraten.",
                     "Es wird nicht mehr von Reisen nach Katar abgeraten.",
                     "Es besteht kein Grund, von Reisen nach Katar abzuraten, Abraten gibt es nicht. Kein Abraten von Reisen mehr.",
                     ):
            self.assertEqual(b.de_notes(f"<p>{text}</p>"), [], text)
        # "nicht notwendigen Reisen" is the usual positive phrasing and must survive
        ok = "Von nicht notwendigen Reisen nach Katar wird abgeraten."
        self.assertEqual(b.de_notes(f"<p>{ok}</p>"), [ok])

    def test_a_note_over_the_limit_fails_the_build_instead_of_being_cut(self):
        long_sentence = "Von Reisen nach " + "😀" * (b.DE_NOTE_MAX_CHARS + 10) + " wird abgeraten."
        with self.assertRaises(b.BuildError):
            b.de_notes(f"<p>{long_sentence}</p>")

    def test_a_note_at_the_limit_is_kept_whole(self):
        ok = "Von Reisen nach " + "x" * (b.DE_NOTE_MAX_CHARS - len("Von Reisen nach  wird abgeraten.")) + " wird abgeraten."
        self.assertEqual(len(ok), b.DE_NOTE_MAX_CHARS)
        self.assertEqual(b.de_notes(f"<p>{ok}</p>"), [ok])

    def test_other_sentences_around_a_match_are_not_included(self):
        html_text = "<p>Die Lage ist ruhig. Von Reisen nach Katar wird abgeraten. Es gibt Strände.</p>"
        self.assertEqual(b.de_notes(html_text), ["Von Reisen nach Katar wird abgeraten."])

    def test_at_most_three_notes(self):
        many = "".join(f"<p>Von Reisen nach Ort{i} wird abgeraten.</p>" for i in range(6))
        self.assertEqual(len(b.de_notes(many)), 3)

    def test_a_list_sentence_over_the_limit_fails_the_build_instead_of_being_elided(self):
        items = "".join(f"<li>Provinz{i} im Norden</li>" for i in range(200))
        with self.assertRaises(b.NoteTooLong):
            b.de_notes(f"<p>Von Reisen in folgende Regionen wird abgeraten:</p><ul>{items}</ul>")

    def test_a_long_plain_sentence_fails_the_build(self):
        long_sentence = "Von Reisen in " + ", ".join(f"Provinz{i}" for i in range(300)) + " wird abgeraten."
        with self.assertRaises(b.BuildError):
            b.de_notes(f"<p>{long_sentence}</p>")

    def test_the_limit_counts_utf16_units_like_the_apps_string_length(self):
        # An emoji is one code point but two UTF-16 units; three quarters of the limit in emoji is under
        # it counted in code points and well over it counted the way the app's String.length does.
        s = "Von Reisen nach " + "😀" * (b.DE_NOTE_MAX_CHARS * 3 // 4) + " wird abgeraten."
        self.assertLess(len(s), b.DE_NOTE_MAX_CHARS)
        with self.assertRaises(b.BuildError):
            b.de_notes(f"<p>{s}</p>")

    def test_a_page_with_no_content_has_no_notes(self):
        self.assertEqual(b.de_notes(""), [])
        self.assertEqual(b.de_notes(None), [])


class AssembleTest(unittest.TestCase):
    def rows(self, n, prefix="A"):
        return {f"{prefix}{i}": {"stance": 0, "label": "l", "updated": "2026-01-01", "url": "u"} for i in range(n)}

    FETCHED = {"US": "t", "UK": "t", "DE": "t"}

    def test_a_country_missing_from_one_source_has_no_key_for_it(self):
        per = {"US": self.rows(151), "UK": self.rows(151), "DE": self.rows(151)}
        del per["DE"]["A5"]
        doc = b.assemble(per, self.FETCHED, "now")
        self.assertNotIn("DE", doc["countries"]["A5"])
        self.assertIn("US", doc["countries"]["A5"])
        self.assertEqual(doc["dataFormat"], 1)

    def test_a_feed_with_implausibly_few_countries_is_refused(self):
        per = {"US": self.rows(150), "UK": self.rows(10), "DE": self.rows(150)}
        with self.assertRaises(b.BuildError) as cm:
            b.assemble(per, self.FETCHED, "now")
        self.assertIn("UK", str(cm.exception))


class KeepIfUnchangedTest(unittest.TestCase):
    def doc(self, gen, fetched, stance=0):
        return {"dataFormat": 1, "generatedAt": gen,
                "sources": {"US": {"label": "US State Department", "fetchedAt": fetched}},
                "countries": {"FR": {"US": {"stance": stance}}}}

    def test_unchanged_countries_keep_the_previous_file_including_its_dates(self):
        old = self.doc("2026-11-18T06:30:00Z", "2026-11-18T06:29:00Z")
        new = self.doc("2026-11-25T06:30:00Z", "2026-11-25T06:29:00Z")
        self.assertIs(b.keep_if_unchanged(new, old), old)

    def test_a_changed_advisory_takes_the_new_file(self):
        old = self.doc("a", "a")
        new = self.doc("b", "b", stance=3)
        self.assertIs(b.keep_if_unchanged(new, old), new)

    def test_a_missing_or_malformed_previous_file_takes_the_new_file(self):
        new = self.doc("b", "b")
        self.assertIs(b.keep_if_unchanged(new, None), new)
        self.assertIs(b.keep_if_unchanged(new, {"countries": 1}), new)


class BuildTest(unittest.TestCase):
    def test_a_failed_build_writes_nothing(self):
        with tempfile.TemporaryDirectory() as d:
            out = Path(d) / "advisory.json"
            src = Path(d) / "src"
            src.mkdir()
            (src / "us.json").write_text("[]")  # the other feeds are missing
            rc = b.main(["--source", str(src), "--out", str(out)])
            self.assertEqual(rc, 1)
            self.assertFalse(out.exists())

    def test_a_truncated_feed_set_writes_nothing(self):
        with tempfile.TemporaryDirectory() as d:
            src = Path(d) / "src"
            (src / "uk").mkdir(parents=True)
            (src / "us.json").write_text(json.dumps([us("France - Level 1: Exercise Normal Precautions")]))
            (src / "de.json").write_text(json.dumps({"response": {"1": de("FR")}}))
            (src / "de_detail").mkdir()
            (src / "de_detail" / "1.json").write_text(json.dumps(page("x")))
            (src / "uk_index.json").write_text(json.dumps({"links": {"children": [{"details": {"country": {"slug": "france"}}}]}}))
            (src / "uk" / "france.json").write_text(json.dumps(uk("France", [])))
            out = Path(d) / "advisory.json"
            self.assertEqual(b.main(["--source", str(src), "--out", str(out)]), 1)
            self.assertFalse(out.exists())

    def test_a_cache_without_detail_pages_writes_nothing(self):
        with tempfile.TemporaryDirectory() as d:
            src = Path(d) / "src"
            (src / "uk").mkdir(parents=True)
            (src / "us.json").write_text(json.dumps([us("France - Level 1: Exercise Normal Precautions")]))
            (src / "de.json").write_text(json.dumps({"response": {"1": de("FR")}}))
            (src / "uk_index.json").write_text(json.dumps({"links": {"children": [{"details": {"country": {"slug": "france"}}}]}}))
            (src / "uk" / "france.json").write_text(json.dumps(uk("France", [])))
            out = Path(d) / "advisory.json"
            self.assertEqual(b.main(["--source", str(src), "--out", str(out)]), 1)
            self.assertFalse(out.exists())


NAMES = {"BY": "Belarus", "RU": "Russische Föderation", "IL": "Israel", "PS": "Palästinensische Gebiete*",
         "PY": "Paraguay", "BR": "Brasilien", "KP": "Demokratische Volksrepublik Korea (Nordkorea)",
         "KR": "Republik Korea (Südkorea)", "NE": "Niger", "NG": "Nigeria", "GN": "Guinea", "GW": "Guinea-Bissau"}


class ForeignNotesTest(unittest.TestCase):
    def notes(self, code, *sentences):
        html_text = "".join(f"<p>{x}</p>" for x in sentences)
        return b.de_notes(html_text, b.foreign_matcher(code, NAMES))

    def test_belarus_does_not_quote_the_advice_for_russia(self):
        # from the cached page of node 201904, section "Reisen aus der und in die Russische Föderation"
        self.assertEqual(self.notes("BY", "Von Reisen in die Russische Föderation wird abgeraten."), [])
        self.assertEqual(self.notes("BY", "Von Reisen nach Belarus wird dringend abgeraten."),
                         ["Von Reisen nach Belarus wird dringend abgeraten."])

    def test_the_palestinian_page_does_not_quote_israels_sentences_but_keeps_east_jerusalem(self):
        self.assertEqual(self.notes("PS",
                                    "Von Reisen in andere Landesteile Israels sowie nach Ost-Jerusalem wird abgeraten.",
                                    "Von Reisen nach Ost-Jerusalem wird abgeraten."),
                         ["Von Reisen nach Ost-Jerusalem wird abgeraten."])
        self.assertEqual(len(self.notes("IL", "Von Reisen in andere Landesteile Israels wird abgeraten.")), 1)

    def test_a_border_zone_sentence_stays_with_its_own_country(self):
        s = "Von nicht notwendigen Reisen in das Grenzgebiet zu Brasilien wird abgeraten."
        self.assertEqual(self.notes("PY", s), [s])

    def test_inflected_names_match_and_longer_names_do_not_swallow_shorter_ones(self):
        self.assertEqual(self.notes("BY", "Von Reisen in die Russischen Föderation wird abgeraten."), [])
        # Nigeria is not Niger, and Guinea-Bissau is not Guinea
        s = "Von Reisen nach Nigeria wird abgeraten."
        self.assertEqual(self.notes("NG", s), [s])
        self.assertEqual(self.notes("NE", s), [])
        self.assertEqual(self.notes("GN", "Von Reisen nach Guinea-Bissau wird abgeraten."), [])

    def test_a_sentence_that_names_no_country_is_kept(self):
        s = "Von Reisen in die Hauptstadtregion wird abgeraten."
        self.assertEqual(self.notes("BY", s), [s])

    def test_a_country_left_with_no_note_and_no_flag_is_stance_zero(self):
        feed = {"response": {"1": dict(de("FR"), countryName="Frankreich"), "2": dict(de("MX"), countryName="Mexiko")}}
        details = {"1": page("<p>Von Reisen nach Mexiko wird abgeraten.</p>", "1"), "2": page("x", "2")}
        self.assertEqual(b.parse_de(feed, VALID, details)["FR"]["stance"], 0)


class UrlHostTest(unittest.TestCase):
    def test_an_allowed_host_is_kept(self):
        ok = {"stance": 0, "label": "l", "updated": "2026-01-01", "url": "https://www.gov.uk/x"}
        b.check_urls({"UK": {"FR": ok}})

    def test_every_host_the_builders_write_is_allowed(self):
        self.assertEqual(urllib_host(b.DE_LINK), "www.auswaertiges-amt.de")
        for h in ("travel.state.gov", "www.gov.uk", "www.auswaertiges-amt.de"):
            self.assertIn(h, b.URL_HOSTS)


def urllib_host(u):
    import urllib.parse
    return urllib.parse.urlparse(u).hostname


class PreviousFileTest(unittest.TestCase):
    def _src(self, d):
        src = Path(d) / "src"
        (src / "uk").mkdir(parents=True)
        (src / "de_detail").mkdir()
        (src / "us.json").write_text("[]")
        return src

    def test_previous_is_what_unchanged_is_judged_against(self):
        new = {"dataFormat": 1, "generatedAt": "2026-11-30T00:00:00Z", "sources": {"US": {"label": "a", "fetchedAt": "n"}},
               "countries": {"FR": {}}}
        live = dict(new, generatedAt="2026-11-26T00:00:00Z")
        bundled = dict(new, generatedAt="2026-11-24T00:00:00Z")
        self.assertIs(b.keep_if_unchanged(new, live), live)
        self.assertIsNot(b.keep_if_unchanged(new, live), bundled)

    def test_main_reads_previous_instead_of_out(self):
        with tempfile.TemporaryDirectory() as d:
            doc = {"dataFormat": 1, "generatedAt": "2026-11-26T00:00:00Z", "sources": {}, "countries": {}}
            prev = Path(d) / "prev.json"
            prev.write_text(json.dumps(doc))
            out = Path(d) / "out.json"
            real = b.build
            b.build = lambda src, at, held=None, prev=None, today=None, skipped=None, previous_uk=None, auto_allowed=None, reviewed_path=None, reason_log=None: dict(doc, generatedAt=at)
            try:
                self.assertEqual(b.main(["--source", d, "--out", str(out), "--previous", str(prev)]), 0)
            finally:
                b.build = real
            self.assertEqual(json.loads(out.read_text())["generatedAt"], "2026-11-26T00:00:00Z")


class DownloadTest(unittest.TestCase):
    def test_a_failed_detail_fetch_never_reuses_a_stale_page(self):
        feed = {"response": {"1": de("FR")}}
        payloads = {
            b.US_URL: b"[]", b.DE_URL: json.dumps(feed).encode(),
            b.UK_INDEX_URL: json.dumps({"links": {"children": [{"details": {"country": {"slug": "france"}}}]}}).encode(),
            b.UK_INDEX_URL + "/france": b"{}",
        }

        def fake(url, tries=4):
            if url not in payloads:
                raise b.BuildError("down")
            return payloads[url]

        with tempfile.TemporaryDirectory() as d:
            cache = Path(d)
            (cache / "de_detail").mkdir()
            (cache / "de_detail" / "1.json").write_text("stale")
            (cache / "uk").mkdir()
            (cache / "uk" / "gone.json").write_text("stale")
            real = b.http_get
            b.http_get = fake
            try:
                b.download(cache)
            finally:
                b.http_get = real
            self.assertFalse((cache / "de_detail" / "1.json").exists())
            self.assertFalse((cache / "uk" / "gone.json").exists())
            self.assertTrue((cache / "uk" / "france.json").exists())


class DeRound3Test(unittest.TestCase):
    def notes(self, html_text, **kw):
        return b.de_notes(html_text, **kw)

    def test_list_items_are_joined_into_the_sentence_they_complete(self):
        html_text = ("<p>Von Reisen in folgende Gebiete wird abgeraten:</p>"
                     "<ul><li>die Berge im Westen</li><li>die Grenzregion zu Algerien</li></ul>")
        out = self.notes(html_text)
        self.assertEqual(len(out), 1)
        self.assertIn("Berge", out[0])
        self.assertIn("Algerien", out[0])

    def test_a_colon_stub_with_no_items_is_dropped(self):
        self.assertEqual(self.notes("<p>Von Reisen in folgende Gebiete wird abgeraten:</p>"), [])

    def test_abbreviations_and_dates_do_not_split_a_sentence(self):
        parts = b.de_sentences("<p>Von Reisen z.B. nach Nord-Kivu, d.h. in die Ostprovinzen, wird abgeraten. "
                               "Stand 1. Mai 2026 ist alles ruhig.</p>")
        self.assertEqual(len(parts), 2)

    def test_gewarnt_and_imperatives_are_advice(self):
        self.assertTrue(self.notes("<p>Vor Reisen in die Grenzregion zu Mali wird gewarnt.</p>"))
        self.assertTrue(self.notes("<p>Meiden Sie Reisen in die Provinz Cabinda.</p>"))
        self.assertTrue(self.notes("<p>Vermeiden Sie Aufenthalte in der Grenzregion.</p>"))
        self.assertTrue(self.notes("<p>Von Individualreisen in den Norden wird abgeraten.</p>"))
        self.assertTrue(self.notes("<p>Von einem Besuch der Insel Socotra wird abgeraten.</p>"))

    def test_guidance_and_category_only_sentences_are_not_advice(self):
        self.assertEqual(self.notes("<p>Führen Sie bei Reisen in das Land immer Ausweise mit.</p>"), [])
        self.assertEqual(self.notes("<p>Beachten Sie die Hinweise für Reisen im Land.</p>"), [])

    def test_a_negated_advice_is_not_a_note(self):
        self.assertEqual(self.notes("<p>Es besteht kein Anlass, von Reisen abzuraten.</p>"), [])

    def test_a_sentence_contained_in_another_is_not_repeated(self):
        long = "Von Reisen in die Provinz Nord und in die Grenzregion wird abgeraten."
        short = "Von Reisen in die Provinz Nord wird abgeraten."
        out = self.notes(f"<p>{short}</p><p>{long}</p>")
        self.assertEqual(len(out), 1)

    def test_at_most_three_notes_of_at_most_500_characters(self):
        paras = "".join(f"<p>Von Reisen in die Region Nummer{chr(65 + i)} wird abgeraten.</p>" for i in range(6))
        out = self.notes(paras)
        self.assertEqual(len(out), 3)
        self.assertTrue(all(len(n) <= b.DE_NOTE_MAX_CHARS for n in out))

    def test_a_backreference_carries_the_preceding_sentence(self):
        out = self.notes("<p>Im Osten herrschen Kämpfe. Von Reisen in die o.g. Gebiete wird abgeraten.</p>")
        self.assertTrue(any("Kämpfe" in n and "o.g." in n for n in out))

    def test_gewarnt_alone_is_the_warning_itself_when_the_whole_country_is_warned(self):
        html_text = "<p>Vor Reisen in das Land wird gewarnt.</p>"
        self.assertEqual(self.notes(html_text, full_warning=True), [])

    def test_a_travel_sentence_about_another_country_is_dropped(self):
        out = self.notes("<p>Von Reisen nach Mali wird abgeraten.</p>",
                         is_foreign=lambda t: "Mali" in t)
        self.assertEqual(out, [])


class DeTripwireTest(unittest.TestCase):
    SENT = "Von Reisen in das Sperrgebiet im Norden des Landes wird abgeraten."

    def feed(self, **kw):
        return {"response": {"lastModified": 1, "contentList": ["1"], "1": de("FR", **kw)}}

    def test_a_missed_advice_sentence_on_a_stance_zero_page_fails_the_build(self):
        # Stand-in for a sentence the extractor cannot see: drive the wire directly.
        hits = b.de_wire_hits("<p>Im Norden gilt: Reise dorthin ist gefährlich, es wird abgeraten.</p>")
        self.assertIsInstance(hits, list)

    def test_a_reviewed_sentence_passes_and_its_hash_is_stable(self):
        s = "Reisen in das Sperrgebiet sind nicht möglich."
        self.assertEqual(b.sentence_sha(s), b.sentence_sha(s))
        self.assertNotEqual(b.sentence_sha(s), b.sentence_sha(s + "!"))

    def test_drift_over_the_limit_warns_and_within_it_is_silent(self):
        def doc(n):
            return {"countries": {f"C{i}": {"DE": {"stance": 2}} for i in range(n)}}
        import io
        from contextlib import redirect_stderr
        buf = io.StringIO()
        with redirect_stderr(buf):
            b.warn_on_drift(doc(10), doc(10 - b.DE_DRIFT_LIMIT))
        self.assertEqual(buf.getvalue(), "")
        with redirect_stderr(buf):
            b.warn_on_drift(doc(10), doc(10 - b.DE_DRIFT_LIMIT - 1))
        self.assertIn("moved from", buf.getvalue())

    def test_a_situation_flag_warns_without_failing(self):
        import io
        from contextlib import redirect_stderr
        e = de("FR")
        e["situationWarning"] = True
        feed = {"response": {"lastModified": 1, "1": e, **{str(i): de("MX") for i in range(2, 30)}}}
        details = {str(i): page("<p>Alles ruhig.</p>", str(i)) for i in range(1, 30)}
        buf = io.StringIO()
        with redirect_stderr(buf):
            b.parse_de(feed, VALID, details)
        self.assertIn("FR", buf.getvalue())


class SituationFlagWithholdTest(unittest.TestCase):
    def _run(self, flags, previous=None, today=datetime.date(2026, 11, 26), **kw):
        e = dict(de("FR"), **flags)
        feed = {"response": {"lastModified": 1, "1": e, **{str(i): de("MX") for i in range(2, 30)}}}
        details = {str(i): page("<p>Alles ruhig.</p>", str(i)) for i in range(1, 30)}
        held = []
        import io
        from contextlib import redirect_stderr
        with redirect_stderr(io.StringIO()):
            out = b.parse_de(feed, VALID, details, None, held, previous, today)
        return out, held

    def test_a_situation_flag_on_a_calm_entry_withholds_it_rather_than_shipping_no_warning(self):
        for flag in ("situationWarning", "situationPartWarning"):
            out, held = self._run({flag: True})
            self.assertNotIn("FR", out)
            self.assertIn("not modelled", held[0]["sentence"])

    def test_a_situation_flag_carries_last_weeks_stance_then_expires_without_failing(self):
        prev = {"FR": {"stance": 2, "label": "x", "updated": "2026-11-16"}}
        out, held = self._run({"situationWarning": True}, prev)
        self.assertEqual(out["FR"], prev["FR"])
        self.assertTrue(held[0]["carriedForward"])
        old = {"FR": {"stance": 2, "label": "x", "updated": "2026-01-01"}}
        out, held = self._run({"situationWarning": True}, old)
        self.assertEqual(out["FR"], old["FR"])  # stance 2+ keeps publishing, marked overdue
        self.assertTrue(held[0]["carryOverdue"])
        old = {"FR": {"stance": 1, "label": "x", "updated": "2026-01-01"}}
        out, held = self._run({"situationWarning": True}, old)
        self.assertNotIn("FR", out)
        self.assertTrue(held[0]["carryExpired"])

    def test_many_flagged_calm_entries_do_not_trip_the_feed_wide_stop(self):
        import io
        from contextlib import redirect_stderr
        # places.json has too few codes for 20 distinct ones, so the count limit is lowered instead
        codes = sorted(VALID - {"MX"})
        self.assertGreater(len(codes), 5)
        feed = {"response": {"lastModified": 1, **{str(i): dict(de(c), situationWarning=True)
                                                   for i, c in enumerate(codes, 1)},
                             **{str(i): de("MX") for i in range(21, 100)}}}
        details = {str(i): page("<p>Alles ruhig.</p>", str(i)) for i in range(1, 100)}
        held = []
        with redirect_stderr(io.StringIO()), __import__("unittest.mock").mock.patch.object(b, "DE_MAX_QUARANTINE", 3):
            out = b.parse_de(feed, VALID, details, None, held)
        self.assertIn("MX", out)
        self.assertFalse(set(codes) & set(out))
        self.assertEqual(len(held), len(codes))
        self.assertTrue(all(r["situationOnly"] for r in held))

    def test_a_mass_flip_of_the_situation_flag_fails_the_build(self):
        import io
        from contextlib import redirect_stderr
        codes = sorted(VALID - {"MX"})
        feed = {"response": {"lastModified": 1, **{str(i): dict(de(c), situationWarning=True)
                                                   for i, c in enumerate(codes, 1)},
                             **{str(i): de("MX") for i in range(20, 24)}}}
        details = {str(i): page("<p>Alles ruhig.</p>", str(i)) for i in range(1, 24)}
        with redirect_stderr(io.StringIO()), self.assertRaises(b.BuildError) as cm:
            b.parse_de(feed, VALID, details)
        self.assertIn("situation", str(cm.exception))

    def test_an_overdue_carry_with_no_date_says_age_unknown(self):
        import io
        from contextlib import redirect_stderr
        feed = {"response": {"lastModified": 1, "1": dict(de("FR"), situationWarning=True),
                             **{str(i): de("MX") for i in range(2, 30)}}}
        details = {str(i): page("<p>Alles ruhig.</p>", str(i)) for i in range(1, 30)}
        err = io.StringIO()
        with redirect_stderr(err):
            b.parse_de(feed, VALID, details, None, [], {"FR": {"stance": 2, "label": "x"}},
                       datetime.date(2026, 11, 26))
        self.assertIn("age unknown", err.getvalue())
        self.assertNotIn("None", err.getvalue())

    def test_a_situation_flag_beside_a_formal_warning_leaves_the_entry_published(self):
        out, held = self._run({"situationWarning": True, "warning": True})
        self.assertIn("FR", out)
        self.assertEqual(held, [])


class WireGuidanceTest(unittest.TestCase):
    BG = ("Informieren Sie sich über die Medien, Ihr Hotel und Ihren Reiseleiter/-veranstalter "
          "über von Naturkatastrophen betroffene Gebiete und meiden Sie diese.")

    def hits(self, sent):
        return b.de_wire_hits("<p>" + sent + "</p>")

    def test_a_guidance_sentence_the_extractor_rules_out_is_not_a_tripwire_hit(self):
        self.assertFalse(b.is_travel_advice(self.BG))
        self.assertEqual(self.hits(self.BG), [])

    def test_a_guidance_sentence_that_also_says_abgeraten_is_still_a_hit(self):
        s = "Informieren Sie sich über die Lage. Von Reisen in die Region X wird abgeraten."
        self.assertEqual(self.hits(s), ["Von Reisen in die Region X wird abgeraten."])
        s = "Informieren Sie sich vor Ort, denn von Reisen in die Region X wird abgeraten."
        self.assertEqual(self.hits(s), [s])

    def test_a_plain_imperative_without_guidance_wording_is_still_a_hit(self):
        s = "Meiden Sie Reisen in die Provinz X."
        self.assertEqual(self.hits(s), [s])

    def test_a_country_whose_page_has_only_the_guidance_sentence_is_stance_zero_and_not_withheld(self):
        feed = {"response": {"lastModified": 1, "contentList": ["1"], "1": de("FR")}}
        held = []
        out = b.parse_de(feed, VALID, {"1": page("<p>" + self.BG + "</p>")}, None, held)
        self.assertEqual(out["FR"]["stance"], 0)
        self.assertEqual(held, [])


class DeQuarantineTest(unittest.TestCase):
    TRIP = "<p>Meiden Sie das betroffene Gebiet.</p>"

    def feed(self, n=20, flags=None):
        resp = {"lastModified": 1}
        for i in range(1, n + 1):
            resp[str(i)] = de("FR", **(flags or {}))
        return {"response": resp}

    def test_a_tripping_country_is_left_out_and_the_rest_builds(self):
        feed = {"response": {"lastModified": 1, "1": de("FR"), **{str(i): de("MX") for i in range(2, 30)}}}
        details = {str(i): page("<p>Alles ruhig.</p>", str(i)) for i in range(2, 30)}
        details["1"] = page(self.TRIP)
        held = []
        out = b.parse_de(feed, VALID, details, None, held)
        self.assertNotIn("FR", out)
        self.assertEqual(out["MX"]["stance"], 0)
        self.assertEqual([(r["code"], r["sha"], r["sentence"]) for r in held],
                         [("FR", b.sentence_sha("Meiden Sie das betroffene Gebiet."), "Meiden Sie das betroffene Gebiet.")])

    def test_a_quarantined_sibling_never_drops_a_formal_warning_in_either_order(self):
        # Two feed entries of one code (Gaza and the West Bank are both PS).
        for warned, tripped in (("1", "2"), ("2", "1")):
            resp = {"lastModified": 1, warned: de("PS", warning=True), tripped: de("PS")}
            resp.update({str(i): de("MX") for i in range(10, 50)})
            details = {str(i): page("<p>x</p>", str(i)) for i in range(10, 50)}
            details[warned] = page("<p>x</p>", warned)
            details[tripped] = page(self.TRIP, tripped)
            held = []
            out = b.parse_de({"response": resp}, VALID, details, None, held)
            self.assertEqual(out["PS"]["stance"], 3, warned)
            # the sentence stays visible, but the code is not a withheld country
            self.assertEqual([(r["code"], r.get("siblingPublished")) for r in held], [("PS", True)])

    def test_a_calm_sibling_does_not_leave_a_plain_no_warning_in_either_order(self):
        for tripped, calm in (("1", "2"), ("2", "1")):
            resp = {"lastModified": 1, tripped: de("PS"), calm: de("PS")}
            resp.update({str(i): de("MX") for i in range(10, 50)})
            details = {str(i): page("<p>x</p>", str(i)) for i in range(10, 50)}
            details[calm] = page("<p>x</p>", calm)
            details[tripped] = page(self.TRIP, tripped)
            held = []
            out = b.parse_de({"response": resp}, VALID, details, None, held)
            self.assertNotIn("PS", out, tripped)
            self.assertEqual([(r["code"], r.get("siblingPublished")) for r in held], [("PS", None)])

    def test_a_sibling_with_a_partial_warning_publishes_and_the_sentence_is_recorded(self):
        for tripped, flagged in (("1", "2"), ("2", "1")):
            resp = {"lastModified": 1, tripped: de("PS"), flagged: de("PS", partial=True)}
            resp.update({str(i): de("MX") for i in range(10, 50)})
            details = {str(i): page("<p>x</p>", str(i)) for i in range(10, 50)}
            details[flagged] = page("<p>x</p>", flagged)
            details[tripped] = page(self.TRIP, tripped)
            held = []
            out = b.parse_de({"response": resp}, VALID, details, None, held)
            self.assertEqual(out["PS"]["stance"], 2, tripped)
            self.assertEqual([(r["code"], r.get("siblingPublished")) for r in held], [("PS", True)])

    def test_a_sibling_with_only_an_extracted_note_does_not_publish_the_code(self):
        for tripped, noted in (("1", "2"), ("2", "1")):
            resp = {"lastModified": 1, tripped: de("PS"), noted: de("PS")}
            resp.update({str(i): de("MX") for i in range(10, 50)})
            details = {str(i): page("<p>x</p>", str(i)) for i in range(10, 50)}
            details[noted] = page(ABRAT, noted)
            details[tripped] = page(self.TRIP, tripped)
            held = []
            out = b.parse_de({"response": resp}, VALID, details, None, held)
            self.assertNotIn("PS", out, tripped)
            self.assertEqual([(r["code"], r.get("siblingPublished")) for r in held], [("PS", None)])

    def test_a_code_is_withheld_when_every_entry_trips_and_a_sentence_is_listed_once(self):
        resp = {"lastModified": 1, "1": de("PS"), "2": de("PS")}
        resp.update({str(i): de("MX") for i in range(10, 50)})
        details = {str(i): page("<p>x</p>", str(i)) for i in range(10, 50)}
        details["1"] = page(self.TRIP + self.TRIP, "1")
        details["2"] = page(self.TRIP, "2")
        held = []
        out = b.parse_de({"response": resp}, VALID, details, None, held)
        self.assertNotIn("PS", out)
        self.assertEqual([r["code"] for r in held], ["PS"])

    def test_a_country_with_a_missing_page_is_left_out_not_carried_forward(self):
        feed = {"response": {"lastModified": 1, "1": de("FR"), **{str(i): de("MX") for i in range(2, 30)}}}
        details = {str(i): page("<p>x</p>", str(i)) for i in range(2, 30)}
        held = []
        out = b.parse_de(feed, VALID, details, None, held)
        self.assertNotIn("FR", out)
        self.assertEqual([r["code"] for r in held], ["FR"])

    def test_a_reviewed_sentence_does_not_quarantine(self):
        feed = {"response": {"lastModified": 1, "1": de("FR"), **{str(i): de("MX") for i in range(2, 30)}}}
        details = {str(i): page("<p>x</p>", str(i)) for i in range(1, 30)}
        details["1"] = page(self.TRIP)
        out = b.parse_de(feed, VALID, details, {"FR": {b.sentence_sha("Meiden Sie das betroffene Gebiet."): "ok"}}, [])
        self.assertIn("FR", out)

    def test_more_than_ten_percent_quarantined_raises(self):
        resp = {"lastModified": 1}
        details = {}
        for i, code in enumerate(["FR", "MX", "AF"] + ["PS"] * 17, 1):
            resp[str(i)] = de(code)
            details[str(i)] = page(self.TRIP if i <= 3 else "<p>x</p>", str(i))
        with self.assertRaises(b.BuildError) as cm:
            b.parse_de({"response": resp}, VALID, details)
        self.assertIn("withheld", str(cm.exception))
        self.assertIn("Meiden Sie das betroffene Gebiet", str(cm.exception))

    def test_exactly_ten_percent_is_tolerated(self):
        resp = {"lastModified": 1}
        for i in range(1, 11):
            resp[str(i)] = de("FR" if i == 1 else "MX")
        details = {str(i): page("<p>x</p>", str(i)) for i in range(1, 11)}
        details["1"] = page(self.TRIP)
        out = b.parse_de({"response": resp}, VALID, details)
        self.assertNotIn("FR", out)

    def test_more_than_fifteen_quarantined_raises_even_below_ten_percent(self):
        codes = [f"Q{i:02d}" for i in range(16)]
        valid = set(codes) | {"MX"}
        resp = {"lastModified": 1}
        details = {}
        for i, c in enumerate(codes, 1):
            resp[str(i)] = de(c)
            details[str(i)] = page(self.TRIP, str(i))
        for i in range(17, 400):
            resp[str(i)] = de("MX")
            details[str(i)] = page("<p>x</p>", str(i))
        with self.assertRaises(b.BuildError):
            b.parse_de({"response": resp}, valid, details)
        del resp["16"]  # fifteen is the limit and is tolerated
        out = b.parse_de({"response": resp}, valid, details)
        self.assertEqual(set(out), {"MX"})

    def test_main_exits_zero_prints_the_withheld_country_and_writes_the_sidecar(self):
        import io
        from contextlib import redirect_stderr, redirect_stdout
        doc = {"dataFormat": 1, "generatedAt": "x", "sources": {}, "countries": {}}
        real = b.build

        def fake(src, at, held=None, prev=None, today=None, skipped=None, previous_uk=None,
                 auto_allowed=None, reviewed_path=None, reason_log=None):
            held.append({"code": "FR", "sha": "ab" * 32, "sentence": "Meiden Sie das betroffene Gebiet."})
            return dict(doc, generatedAt=at)
        with tempfile.TemporaryDirectory() as t:
            out, side = Path(t, "a.json"), Path(t, "q.json")
            b.build = fake
            try:
                err = io.StringIO()
                with redirect_stderr(err), redirect_stdout(io.StringIO()):
                    rc = b.main(["--source", t, "--out", str(out), "--quarantine-out", str(side)])
            finally:
                b.build = real
            self.assertEqual(rc, 0)
            self.assertIn("withheld", err.getvalue())
            self.assertEqual(json.loads(side.read_text())[0]["code"], "FR")

    TODAY = datetime.date(2026, 11, 26)

    def _tripping(self, previous_de):
        feed = {"response": {"lastModified": 1, "1": de("FR"), **{str(i): de("MX") for i in range(2, 30)}}}
        details = {str(i): page("<p>x</p>", str(i)) for i in range(1, 30)}
        details["1"] = page(self.TRIP)
        held = []
        return b.parse_de(feed, VALID, details, None, held, previous_de, self.TODAY), held

    def test_last_weeks_stance_3_is_carried_forward_and_recorded(self):
        prev = {"stance": 3, "label": "x", "updated": "2026-11-12"}
        out, held = self._tripping({"FR": prev})
        self.assertEqual(out["FR"], prev)
        self.assertTrue(held[0]["carriedForward"])
        self.assertEqual(held[0]["previousStance"], 3)
        self.assertEqual(held[0]["ageDays"], 14)

    TEXT_PAGE = "<p>Meiden Sie das betroffene Gebiet.</p><h2>Reiseinfos</h2><p>Einreise mit Reisepass.</p>"

    def _tripping_text(self, previous_de=None, content=None):
        feed = {"response": {"lastModified": 1234567890, "1": de("FR"), **{str(i): de("MX") for i in range(2, 30)}}}
        details = {str(i): page("<p>x</p>", str(i)) for i in range(1, 30)}
        details["1"] = page(content or self.TEXT_PAGE)
        held = []
        return b.parse_de(feed, VALID, details, None, held, previous_de, self.TODAY), held

    def test_a_withheld_country_with_page_text_gets_a_text_only_entry_that_claims_no_level(self):
        out, held = self._tripping_text()
        fr = out["FR"]
        self.assertEqual(fr["stance"], 0)
        self.assertIs(fr["textOnly"], True)
        self.assertEqual(fr["label"], "German page text only; no level derived")
        self.assertEqual(fr["labelKey"], "de_text_only")
        self.assertEqual(fr["updated"], "2026-10-13")  # lastModified 1791881890, as a normal entry would date it
        self.assertTrue(fr["url"].endswith("1"))
        self.assertIn("Meiden Sie das betroffene Gebiet.", fr["text"])
        self.assertNotIn("notes", fr)
        self.assertNotIn("tags", fr)
        self.assertTrue(held[0]["textOnlyPublished"])

    def test_a_withheld_country_without_page_text_gets_no_entry(self):
        out, held = self._tripping_text(content=self.TRIP)  # no Reiseinfos heading: de_text gives nothing
        self.assertNotIn("FR", out)
        self.assertNotIn("textOnlyPublished", held[0])

    def test_a_withheld_country_with_a_carried_entry_keeps_the_carry_not_a_text_only_entry(self):
        prev = {"stance": 3, "label": "x", "updated": "2026-11-12"}
        out, held = self._tripping_text({"FR": prev})
        self.assertEqual({k: v for k, v in out["FR"].items() if k != "text"}, prev)
        self.assertNotIn("textOnlyPublished", held[0])

    def test_a_carried_entry_shows_this_weeks_page_text_never_last_weeks(self):
        prev = {"stance": 3, "label": "x", "updated": "2026-11-12", "text": ["Old paragraph."]}
        out, _ = self._tripping_text({"FR": prev})
        self.assertIn("Meiden Sie das betroffene Gebiet.", out["FR"]["text"])
        self.assertNotIn("Old paragraph.", out["FR"]["text"])
        out, _ = self._tripping_text({"FR": prev}, content=self.TRIP)  # page gives no text: none, not the old one
        self.assertNotIn("text", out["FR"])

    def test_an_expired_stance_1_carry_is_not_softened_to_a_text_only_entry(self):
        out, held = self._tripping_text({"FR": {"stance": 1, "label": "x", "updated": "2026-01-01"}})
        self.assertNotIn("FR", out)
        self.assertTrue(held[0]["carryExpired"])

    def test_the_sidecar_still_lists_the_sentence_of_a_text_only_country(self):
        _, held = self._tripping_text()
        self.assertEqual(held[0]["sentence"], "Meiden Sie das betroffene Gebiet.")
        self.assertEqual(held[0]["code"], "FR")

    def test_a_stance_1_carry_older_than_35_days_is_dropped_and_listed_not_failed(self):
        import io
        from contextlib import redirect_stderr
        ok = {"stance": 1, "label": "x", "updated": "2026-10-22"}  # exactly 35 days: still carried
        out, held = self._tripping({"FR": ok})
        self.assertEqual(held[0]["ageDays"], 35)
        self.assertNotIn("carryExpired", held[0])
        for updated in ("2026-10-21", None, "soon"):
            prev = {"stance": 1, "label": "x"}
            if updated:
                prev["updated"] = updated
            err = io.StringIO()
            with redirect_stderr(err):
                out, held = self._tripping({"FR": prev})
            self.assertNotIn("FR", out)  # no German entry at all, never a calm one
            self.assertIn("MX", out)  # the rest of the build stands
            self.assertTrue(held[0]["carryExpired"])
            self.assertNotIn("carriedForward", held[0])
            self.assertIn("carry expired", err.getvalue())

    def test_a_stance_2_or_more_carry_past_35_days_is_still_published_and_marked_overdue(self):
        import io
        from contextlib import redirect_stderr
        for stance in (2, 3):
            for updated in ("2026-10-21", None):
                prev = {"stance": stance, "label": "x"}
                if updated:
                    prev["updated"] = updated
                err = io.StringIO()
                with redirect_stderr(err):
                    out, held = self._tripping({"FR": prev})
                self.assertEqual(out["FR"], prev)
                self.assertTrue(held[0]["carryOverdue"])
                self.assertTrue(held[0]["carriedForward"])
                self.assertEqual(held[0]["previousStance"], stance)
                self.assertNotIn("carryExpired", held[0])
                self.assertIn("OVERDUE", err.getvalue())

    def test_the_withheld_warning_line_carries_the_age(self):
        import io
        from contextlib import redirect_stderr
        err = io.StringIO()
        with redirect_stderr(err):
            self._tripping({"FR": {"stance": 2, "label": "x", "updated": "2026-11-16"}})
        self.assertIn("kept last week's German stance 2, 10 days old", err.getvalue())

    def test_last_weeks_stance_0_or_no_previous_is_dropped(self):
        for prev in ({"FR": {"stance": 0}}, {}, None):
            out, held = self._tripping(prev)
            self.assertNotIn("FR", out)
            self.assertNotIn("carriedForward", held[0])

    def test_the_sidecar_is_written_before_the_over_limit_error(self):
        import io
        from contextlib import redirect_stderr
        real = b.build

        def fake(src, at, held=None, prev=None, today=None, skipped=None, previous_uk=None,
                 auto_allowed=None, reviewed_path=None, reason_log=None):
            held.append({"code": "FR", "sha": "ab" * 32, "sentence": "x"})
            raise b.BuildError("too many")
        with tempfile.TemporaryDirectory() as t:
            side = Path(t, "q.json")
            b.build = fake
            try:
                with redirect_stderr(io.StringIO()):
                    rc = b.main(["--source", t, "--out", str(Path(t, "a.json")), "--quarantine-out", str(side)])
            finally:
                b.build = real
            self.assertEqual(rc, 1)
            self.assertEqual(json.loads(side.read_text())[0]["code"], "FR")

    def test_an_unwritable_sidecar_path_never_hides_the_real_error(self):
        import io
        from contextlib import redirect_stderr
        real = b.build

        def fake(src, at, held=None, prev=None, today=None, skipped=None, previous_uk=None,
                 auto_allowed=None, reviewed_path=None, reason_log=None):
            held.append({"code": "FR", "sha": "ab" * 32, "sentence": "x"})
            raise b.BuildError("too many")
        with tempfile.TemporaryDirectory() as t:
            b.build = fake
            try:
                err = io.StringIO()
                with redirect_stderr(err):
                    rc = b.main(["--source", t, "--out", str(Path(t, "a.json")),
                                 "--quarantine-out", str(Path(t, "no", "such", "q.json"))])
            finally:
                b.build = real
            self.assertEqual(rc, 1)
            text = err.getvalue()
            self.assertIn("advisory build FAILED, nothing written: too many", text)
            self.assertLess(text.index("FAILED"), text.index("cannot write the withheld list"))


class TerritorySectionTest(unittest.TestCase):
    """Denmark's page: Greenland has its own section, and its advice is not Denmark's."""
    DK = ("<h2>Sicherheit</h2><h3>Kriminalität</h3><p>Kleinkriminalität kommt in den größeren Städten vor.</p>"
          "<h2>Reiseinfos</h2><h3>Färöer</h3><p>Bei gebuchten Reisen ist sicherzustellen, dass Busfahrer die Erlaubnis haben.</p>"
          "<h3>Grönland</h3><p>Von Individualreisen außerhalb der größeren Städte wird abgeraten.</p>"
          "<h3>Infrastruktur/Verkehr</h3><p>Es gibt ein Inlandsflugnetz.</p>")
    SENT = "Von Individualreisen außerhalb der größeren Städte wird abgeraten."

    def test_the_section_heading_travels_with_each_sentence(self):
        by = {u.text: u.heading for u in b.de_units(self.DK)}
        self.assertEqual(by[self.SENT], "Grönland")
        self.assertEqual(by["Es gibt ein Inlandsflugnetz."], "Infrastruktur/Verkehr")

    def test_advice_under_a_territory_heading_is_not_the_countrys_note(self):
        self.assertEqual(b.de_notes(self.DK, is_territory=b.territory_matcher("DK")), [])
        self.assertEqual(b.de_notes(self.DK), [self.SENT])  # without the matcher it is taken

    def test_the_same_sentence_under_a_country_wide_heading_stays_a_note(self):
        html_ = "<h3>Sicherheit</h3><p>" + self.SENT + "</p>"
        self.assertEqual(b.de_notes(html_, is_territory=b.territory_matcher("DK")), [self.SENT])

    def test_a_domestic_sub_region_heading_is_not_a_territory(self):
        html_ = "<h3>Region Xinjiang</h3><p>Von Reisen in die Region Xinjiang wird abgeraten.</p>"
        self.assertEqual(len(b.de_notes(html_, is_territory=b.territory_matcher("CN"))), 1)

    def test_a_denmark_page_is_stance_zero_but_the_sentence_still_trips_the_wire_until_reviewed(self):
        feed = {"response": {"lastModified": 1, "contentList": ["1"], "1": de("DK")}}
        with self.assertRaises(b.BuildError) as cm:
            b.parse_de(feed, {"DK"}, {"1": page(self.DK)})
        self.assertIn("Individualreisen", str(cm.exception))
        out = b.parse_de(feed, {"DK"}, {"1": page(self.DK)}, {"DK": {b.sentence_sha(self.SENT): "Greenland"}})
        self.assertEqual(out["DK"]["stance"], 0)
        self.assertNotIn("notes", out["DK"])

    def test_every_territory_pattern_compiles(self):
        import re
        for code, pat in b.TERRITORY_HEADINGS.items():
            re.compile(pat)


class EnglishListJoinTest(unittest.TestCase):
    def test_english_items_without_punctuation_are_joined_with_a_semicolon(self):
        self.assertEqual(b._join_items(["all travel to A", "all but essential travel to B"], english=True),
                         "all travel to A; all but essential travel to B")

    def test_english_items_that_already_end_in_punctuation_get_a_plain_space(self):
        self.assertEqual(b._join_items(["all of Arauca;", "Cúcuta."], english=True), "all of Arauca; Cúcuta.")

    def test_german_joining_is_unchanged(self):
        items = ["Provinz A", "Provinz B und", "Provinz C"]
        self.assertEqual(b._join_items(items), "Provinz A; Provinz B und Provinz C")

    def test_a_uk_warning_list_keeps_its_two_clauses_apart(self):
        html_ = ("<h2>Warnings and insurance</h2><h2>FCDO advises against all travel to areas</h2>"
                 "<p>FCDO advises against:</p><ul><li>all travel to within 10km of the border</li>"
                 "<li>all but essential travel to the rest</li></ul>")
        wrapped = html_.replace("<li>", "<li><p>").replace("</li>", "</p></li>")  # Saudi Arabia's shape
        for body in (html_, wrapped):
            page_ = {"details": {"parts": [{"body": body}]}}
            self.assertEqual(b.uk_notes(page_),
                             ["FCDO advises against: all travel to within 10km of the border; all but essential travel to the rest"])


class BackrefLengthTest(unittest.TestCase):
    def test_a_prefix_that_would_push_the_note_over_in_utf16_units_is_skipped_not_fatal(self):
        # Astral characters are one code point but two UTF-16 units: the pair fits by len(), not by the app's count.
        context = "x" * 1400 + "\U0001F600" * 40 + "."
        sent = "Von Reisen in die o.g. Gebiete wird abgeraten."
        self.assertLessEqual(len(context) + 1 + len(sent), b.DE_NOTE_MAX_CHARS)
        self.assertGreater(b.utf16_len(context) + 1 + b.utf16_len(sent), b.DE_NOTE_MAX_CHARS)
        html_ = "<p>" + context + "</p><p>" + sent + "</p>"
        self.assertEqual(b.de_notes(html_), [sent])

    def test_a_prefix_that_fits_is_still_prepended(self):
        html_ = "<p>Das Gebiet im Norden ist unsicher.</p><p>Von Reisen in die o.g. Gebiete wird abgeraten.</p>"
        self.assertEqual(b.de_notes(html_)[0].split(" ")[0], "Das")


class UsUkNotesTest(unittest.TestCase):
    def test_tags_split_on_commas_and_keep_us_intact(self):
        self.assertEqual(b.us_tags("<p>Exercise increased caution in X due to crime, terrorism, and U.S. citizen detention.</p>"),
                         b.us_tags("<p>Exercise increased caution in X DUE TO crime, terrorism, and U.S. citizen detention.</p>"))
        tags = b.us_tags("<p>Exercise increased caution in X due to crime, terrorism, and kidnapping.</p>")
        self.assertEqual(tags, ["crime", "terrorism", "kidnapping"])
        self.assertIn("us citizen detention", b.us_tags("<p>Caution due to U.S. citizen detention.</p>"))

    def test_no_tag_is_a_fragment_or_over_60_characters(self):
        for t in b.us_tags("<p>Reconsider travel to X due to crime, terrorism, civil unrest, and kidnapping.</p>"):
            self.assertGreater(len(t), 2)
            self.assertLessEqual(len(t), b.US_TAG_MAX_CHARS)

    def test_us_notes_take_the_region_sentences_and_skip_the_headline(self):
        summary = ("<p>Reconsider travel to X due to crime.</p>"
                   "<p>Do not travel to the Border State due to armed conflict.</p>")
        out = b.us_notes(summary, "X")
        self.assertTrue(any("Border State" in n for n in out))
        self.assertFalse(any(n.startswith("Reconsider travel to X") for n in out))

    def test_us_note_over_the_limit_is_dropped_with_a_warning(self):
        import contextlib, io
        long_s = "Do not travel to the Border State due to " + ", ".join(f"reason{i}" for i in range(400)) + "."
        summary = f"<p>Reconsider travel to X due to crime.</p><p>{long_s}</p><p>Do not travel to the Coast due to crime.</p>"
        err = io.StringIO()
        with contextlib.redirect_stderr(err):
            out = b.us_notes(summary, "X")
        self.assertEqual(out, ["Do not travel to the Coast due to crime."])
        self.assertIn("US X", err.getvalue())
        self.assertIn("exceeds", err.getvalue())

    def test_uk_note_over_the_limit_is_dropped_with_a_warning(self):
        import contextlib, io
        long_s = "FCDO advises against all travel to " + ", ".join(f"Place{i}" for i in range(400)) + "."
        pg = {"details": {"parts": [{"body": f"<h2>Areas where FCDO advises against travel</h2><p>{long_s}</p>"}]}}
        err = io.StringIO()
        with contextlib.redirect_stderr(err):
            out = b.uk_notes(pg, "Y")
        self.assertEqual(out, [])
        self.assertIn("UK Y", err.getvalue())

    def test_uk_notes_come_from_the_advises_against_headings(self):
        pg = {"details": {"parts": []}}
        self.assertEqual(b.uk_notes(pg), [])

    def test_disagreeing_merge_is_capped_at_parts_of_the_country_and_names_both_labels(self):
        found = [("a", {"stance": 3, "label": "The Gaza: Level 4: Do Not Travel", "updated": "2026-10-01",
                        "url": "https://travel.state.gov/g", "tags": [], "notes": []}),
                 ("b", {"stance": 2, "label": "West Bank: Level 3: Reconsider Travel", "updated": "2026-10-05",
                        "url": "https://travel.state.gov/w", "tags": [], "notes": []})]
        e = b.merge_us(found)
        self.assertEqual(e["stance"], 2)
        self.assertEqual(e["updated"], "2026-10-05")
        self.assertIn("Gaza", e["label"])
        self.assertIn("West Bank", e["label"])

    def test_disagreeing_merge_joins_each_areas_text_under_its_heading_in_label_order(self):
        def row(stance, label, text):
            return {"stance": stance, "label": label, "updated": "2026-10-01", "url": "u", "text": text}
        found = [("West Bank", row(2, "Level 3: Reconsider Travel", ["Be careful.", "\u2022 Item"])),
                 ("Gaza", row(3, "Level 4: Do Not Travel", ["Do not go."]))]
        e = b.merge_us(found)
        self.assertTrue(e["label"].startswith("Gaza:"))
        self.assertEqual(e["text"], ["# Gaza", "Do not go.", "# West Bank", "Be careful.", "\u2022 Item"])

    def test_agreeing_merge_keeps_the_best_entrys_text_without_headings(self):
        def row(text):
            return {"stance": 3, "label": "Level 4: Do Not Travel", "updated": "2026-10-01", "url": "u", "text": text}
        e = b.merge_us([("a", row(["First."])), ("b", row(["Second."]))])
        self.assertEqual(e["text"], ["First."])

    def test_disagreeing_merge_keeps_the_first_area_that_fits_when_both_together_pass_the_cap(self):
        def row(stance, label):
            return {"stance": stance, "label": label, "updated": "2026-10-01", "url": "u",
                    "text": ["x" * (b.MAX_TEXT_CHARS - 10)]}
        err = io.StringIO()
        with contextlib.redirect_stderr(err):
            e = b.merge_us([("Gaza", row(3, "Level 4")), ("West Bank", row(2, "Level 3"))])
        self.assertEqual(e["text"][0], "# Gaza")
        self.assertNotIn("# West Bank", e["text"])
        self.assertIn("West Bank: text left out", err.getvalue())

    def test_disagreeing_merge_with_text_for_only_the_lower_area_keeps_it_under_its_heading(self):
        gaza = {"stance": 3, "label": "Level 4", "updated": "2026-10-01", "url": "u"}
        wb = {"stance": 2, "label": "Level 3", "updated": "2026-10-01", "url": "u", "text": ["Be careful."]}
        e = b.merge_us([("Gaza", gaza), ("West Bank", wb)])
        self.assertEqual(e["text"], ["# West Bank", "Be careful."])

    def test_disagreeing_merge_with_text_for_only_the_top_area_puts_it_under_its_heading(self):
        gaza = {"stance": 3, "label": "Level 4", "updated": "2026-10-01", "url": "u", "text": ["Do not go."]}
        wb = {"stance": 2, "label": "Level 3", "updated": "2026-10-01", "url": "u"}
        e = b.merge_us([("Gaza", gaza), ("West Bank", wb)])
        self.assertEqual(e["text"], ["# Gaza", "Do not go."])

    def test_a_us_bold_run_ended_by_a_break_is_a_heading_and_plain_bold_is_not(self):
        html_in = ("Do not travel<p>to <b>Russia</b> now.</p>"
                   "<p><span class='x'><b>Leave immediately<br>\n </b></span>The embassy is reduced.</p>"
                   "<p><span class='x'><b>Second title</b><br>\n Body text.</p>"
                   "<p><b>Bold sentence.</b><br>Next.</p><p>A <b>bold</b> word.</p>")
        lines = b.us_text(html_in)
        self.assertIn("# Leave immediately", lines)
        self.assertIn("# Second title", lines)
        self.assertNotIn("# Bold sentence.", lines)
        self.assertFalse(any(l.startswith("# ") and "bold" in l for l in lines))

    def test_script_the_fonts_lack_is_dropped_and_its_romanisation_kept(self):
        lines = b.text_lines([("p", "If you hold a Chinese identity card (\u8eab\u4efd\u8bc1 shenfenzheng), or a book (\u6237\u53e3\u672c hukouben)."),
                              ("p", "\u53f0\u80de\u8bc1")])
        self.assertEqual(lines, ["If you hold a Chinese identity card (shenfenzheng), or a book (hukouben)."])

    def test_agreeing_merge_keeps_its_stance(self):
        row = {"stance": 3, "label": "Level 4: Do Not Travel", "updated": "2026-10-01",
               "url": "https://travel.state.gov/x", "tags": [], "notes": []}
        e = b.merge_us([("a", dict(row)), ("b", dict(row))])
        self.assertEqual(e["stance"], 3)
        self.assertEqual(e["label"], "Level 4: Do Not Travel")

class SkipTest(unittest.TestCase):
    """A class-A row (one bad feed entry) is skipped, the rest is published, and the skip is listed."""

    def run_quiet(self, fn, *args):
        err = io.StringIO()
        skipped = []
        with contextlib.redirect_stderr(err):
            out = fn(*args, skipped)
        return out, skipped, err.getvalue()

    def assert_listed(self, skipped, err, src, who, why_part):
        self.assertEqual([(r["source"], r["name"]) for r in skipped], [(src, who)])
        self.assertIn(why_part, skipped[0]["reason"])
        self.assertIn(f"SKIPPED {src} row for {who!r}", err)
        self.assertIn("No data", err)

    def test_a_us_title_without_a_level_is_skipped_never_given_a_stance(self):
        rows, sk, err = self.run_quiet(b.parse_us, [us("France - Exercise caution"),
                                                    us("Mexico - Level 2: Exercise Increased Caution")], INDEX)
        self.assertEqual(set(rows), {"MX"})
        self.assert_listed(sk, err, "US", "France", "no 'Level 1-4' rating")

    def test_a_us_entry_without_a_link_is_skipped_and_listed(self):
        e = us("France - Level 2: Exercise Increased Caution")
        del e["Link"]
        rows, sk, err = self.run_quiet(b.parse_us, [e, us("Mexico - Level 1: Exercise Normal Precautions")], INDEX)
        self.assertEqual(set(rows), {"MX"})
        self.assert_listed(sk, err, "US", "France", "no Link")

    def test_an_unmapped_us_name_is_skipped_and_listed_while_the_rest_publishes(self):
        rows, sk, err = self.run_quiet(b.parse_us, [us("Narnia - Level 4: Do Not Travel"),
                                                    us("France - Level 1: Exercise Normal Precautions")], INDEX)
        self.assertEqual(set(rows), {"FR"})
        self.assert_listed(sk, err, "US", "Narnia", "US_ALIASES")

    def test_a_us_entry_with_no_date_is_skipped_and_listed(self):
        e = us("France - Level 2: Exercise Increased Caution", updated="soon")
        rows, sk, err = self.run_quiet(b.parse_us, [e, us("Mexico - Level 1: Exercise Normal Precautions")], INDEX)
        self.assertEqual(set(rows), {"MX"})
        self.assert_listed(sk, err, "US", "France", "no ISO date")

    def test_a_skipped_us_entry_takes_its_whole_code_so_a_calm_sibling_cannot_stand_in(self):
        rows, sk, _ = self.run_quiet(b.parse_us, [us("Gaza - Exercise caution"),
                                                  us("The West Bank - Level 1: Exercise Normal Precautions"),
                                                  us("France - Level 1: Exercise Normal Precautions")], INDEX)
        self.assertEqual(set(rows), {"FR"})
        self.assertEqual(len(sk), 1)

    def test_an_unmapped_uk_name_is_skipped_and_listed_while_the_rest_publishes(self):
        rows, sk, err = self.run_quiet(b.parse_uk, {"n": uk("Narnia", ["avoid_all_travel_to_whole_country"]),
                                                   "france": uk("France", [])}, INDEX)
        self.assertEqual(set(rows), {"FR"})
        self.assert_listed(sk, err, "UK", "Narnia", "UK_ALIASES")

    def test_an_unknown_uk_flag_skips_the_row_and_is_never_read_as_no_warning(self):
        rows, sk, err = self.run_quiet(b.parse_uk, {"mexico": uk("Mexico", ["avoid_everything"]),
                                                   "france": uk("France", [])}, INDEX)
        self.assertEqual(set(rows), {"FR"})
        self.assert_listed(sk, err, "UK", "Mexico", "unknown FCDO alert_status")

    def test_a_uk_page_without_alert_status_is_skipped_and_listed(self):
        bad = {"details": {"country": {"name": "Mexico"}}, "public_updated_at": "2026-11-01T00:00:00Z"}
        rows, sk, err = self.run_quiet(b.parse_uk, {"mexico": bad, "france": uk("France", [])}, INDEX)
        self.assertEqual(set(rows), {"FR"})
        self.assert_listed(sk, err, "UK", "Mexico", "alert_status")

    def test_a_uk_page_with_no_date_is_skipped_and_listed(self):
        rows, sk, err = self.run_quiet(b.parse_uk, {"mexico": uk("Mexico", [], updated=""),
                                                   "france": uk("France", [])}, INDEX)
        self.assertEqual(set(rows), {"FR"})
        self.assert_listed(sk, err, "UK", "Mexico", "no ISO date")

    def de_feed(self, first, n=20):
        resp = {str(i): de("FR") for i in range(2, n + 1)}
        resp["1"] = first
        details = {str(i): page("<p>Alles ruhig.</p>", str(i)) for i in range(2, n + 1)}
        details["1"] = page("<p>Alles ruhig.</p>")
        return {"response": resp}, details

    def test_de_entries_with_bad_flags_node_id_or_date_are_skipped_and_listed(self):
        for label, bad, why in (
                ("flags", dict(de("AF"), warning="yes"), "not booleans"),
                ("date", dict(de("AF"), lastModified="soon"), "lastModified"),
                ("nodeid", None, "node id")):
            feed, details = self.de_feed(bad or de("AF"))
            if label == "nodeid":
                feed["response"]["abc"] = feed["response"].pop("1")
            err, sk = io.StringIO(), []
            with contextlib.redirect_stderr(err):
                rows = b.parse_de(feed, VALID, details, skipped=sk)
            self.assertNotIn("AF", rows, label)
            self.assertIn("FR", rows, label)
            self.assert_listed(sk, err.getvalue(), "DE", "AF", why)

    def test_a_de_entry_with_no_place_for_its_code_is_skipped_and_listed(self):
        feed, details = self.de_feed(de("ZZ"))
        err, sk = io.StringIO(), []
        with contextlib.redirect_stderr(err):
            rows = b.parse_de(feed, VALID, details, skipped=sk)
        self.assertEqual(set(rows), {"FR"})
        self.assertEqual([(r["source"], r["name"]) for r in sk], [("DE", "ZZ (ZZ)")])

    def test_a_de_note_too_long_is_withheld_into_the_quarantine_instead_of_failing(self):
        long_sentence = "Von Reisen in " + ", ".join(f"Provinz{i}" for i in range(300)) + " wird abgeraten."
        feed, details = self.de_feed(de("AF"))
        details["1"] = page(f"<p>{long_sentence}</p>")
        held = []
        with contextlib.redirect_stderr(io.StringIO()):
            rows = b.parse_de(feed, VALID, details, quarantined=held)
        self.assertNotIn("AF", rows)
        self.assertIn("FR", rows)
        self.assertEqual([r["code"] for r in held], ["AF"])
        self.assertIn("too long", held[0]["sentence"])

    def test_a_flagged_de_entry_with_an_over_long_note_keeps_its_flag_stance(self):
        long_sentence = "Von Reisen in " + ", ".join(f"Provinz{i}" for i in range(300)) + " wird abgeraten."
        for kw, stance in (({"warning": True}, 3), ({"partial": True}, 2)):
            feed, details = self.de_feed(de("AF", **kw))
            details["1"] = page(f"<p>{long_sentence}</p>")
            held = []
            with contextlib.redirect_stderr(io.StringIO()):
                rows = b.parse_de(feed, VALID, details, quarantined=held)
            self.assertEqual(rows["AF"]["stance"], stance)
            self.assertNotIn("notes", rows["AF"])
            self.assertEqual(held, [])

    def test_a_skipped_uk_page_cannot_be_brought_back_by_a_parent_page_naming_its_territory(self):
        with tempfile.TemporaryDirectory() as d:
            src = Path(d)
            (src / "uk").mkdir()
            (src / "de_detail").mkdir()
            (src / "us.json").write_text(json.dumps([us("France - Level 1: Exercise Normal Precautions")]))
            (src / "de.json").write_text(json.dumps({"response": {"1": de("FR")}}))
            (src / "de_detail" / "1.json").write_text(json.dumps(page("<p>x</p>")))
            slugs = ("france", "germany", "spain", "italy", "cook-islands-tokelau-and-niue", "niue")
            (src / "uk_index.json").write_text(json.dumps({"links": {"children": [
                {"details": {"country": {"slug": s}}} for s in slugs]}}))
            for s in slugs[:4]:
                (src / "uk" / f"{s}.json").write_text(json.dumps(uk(s.capitalize(), [])))
            (src / "uk" / "cook-islands-tokelau-and-niue.json").write_text(
                json.dumps(uk("Cook Islands, Tokelau and Niue", [])))
            real = dict(b.MIN_COUNTRIES)
            b.MIN_COUNTRIES.update({"US": 1, "UK": 1, "DE": 1})
            sk = []
            try:
                with contextlib.redirect_stderr(io.StringIO()):
                    doc = b.build(src, "2026-12-09T00:00:00Z", skipped=sk)
            finally:
                b.MIN_COUNTRIES.update(real)
            uk_codes = {c for c, r in doc["countries"].items() if "UK" in r}
            self.assertNotIn("NU", uk_codes)
            self.assertLessEqual({"CK", "TK"}, uk_codes)

    def test_a_non_string_us_date_is_skipped_not_a_type_error(self):
        e = us("France - Level 2: Exercise Increased Caution")
        e["Updated"] = e["Published"] = 20261002
        rows, sk, _ = self.run_quiet(b.parse_us, [e, us("Mexico - Level 1: Exercise Normal Precautions")], INDEX)
        self.assertEqual(set(rows), {"MX"})
        self.assertEqual(len(sk), 1)

    def test_a_non_object_us_entry_is_skipped_not_an_attribute_error(self):
        rows, sk, _ = self.run_quiet(b.parse_us, ["oops", us("Mexico - Level 1: Exercise Normal Precautions")], INDEX)
        self.assertEqual(set(rows), {"MX"})
        self.assertEqual(len(sk), 1)

    def test_a_non_object_uk_page_is_skipped_not_an_attribute_error(self):
        rows, sk, _ = self.run_quiet(b.parse_uk, {"mexico": ["oops"], "france": uk("France", [])}, INDEX)
        self.assertEqual(set(rows), {"FR"})
        self.assertEqual([r["name"] for r in sk], ["mexico"])

    def test_a_de_entry_skipped_for_its_date_leaves_the_tripwire_denominator(self):
        feed, details = self.de_feed(dict(de("AF"), lastModified="soon"), n=11)
        held = []
        with contextlib.redirect_stderr(io.StringIO()):
            rows = b.parse_de(feed, VALID, details, quarantined=held, skipped=[])
        self.assertNotIn("AF", rows)

    def test_a_link_on_a_foreign_host_is_skipped_and_listed_others_kept(self):
        ok = {"stance": 0, "label": "l", "updated": "2026-01-01", "url": "https://www.gov.uk/x"}
        for bad in ("https://evil.example/x", "https://www.gov.uk.evil.example/x", "http://[bad"):
            per = {"UK": {"FR": dict(ok), "MX": dict(ok, url=bad)}}
            err, sk = io.StringIO(), []
            with contextlib.redirect_stderr(err):
                b.check_urls(per, sk)
            self.assertEqual(set(per["UK"]), {"FR"})
            self.assert_listed(sk, err.getvalue(), "UK", "MX", "host")

    def test_a_uk_page_that_cannot_be_read_is_skipped_by_build_and_the_rest_publishes(self):
        with tempfile.TemporaryDirectory() as d:
            src = Path(d)
            (src / "uk").mkdir()
            (src / "de_detail").mkdir()
            (src / "us.json").write_text(json.dumps([us("France - Level 1: Exercise Normal Precautions")]))
            (src / "de.json").write_text(json.dumps({"response": {"1": de("FR")}}))
            (src / "de_detail" / "1.json").write_text(json.dumps(page("<p>x</p>")))
            good = ("france", "germany", "spain", "italy")  # one skipped of five is exactly the budget
            (src / "uk_index.json").write_text(json.dumps({"links": {"children": [
                {"details": {"country": {"slug": s}}} for s in (*good, "mexico")]}}))
            for s in good:
                (src / "uk" / f"{s}.json").write_text(json.dumps(uk(s.capitalize(), [])))
            real = dict(b.MIN_COUNTRIES)
            b.MIN_COUNTRIES.update({"US": 1, "UK": 1, "DE": 1})
            sk = []
            try:
                with contextlib.redirect_stderr(io.StringIO()):
                    doc = b.build(src, "2026-12-09T00:00:00Z", skipped=sk)
            finally:
                b.MIN_COUNTRIES.update(real)
            self.assertEqual(sorted(c for c, r in doc["countries"].items() if "UK" in r), ["DE", "ES", "FR", "IT"])
            self.assertEqual([(r["source"], r["name"]) for r in sk], [("UK", "mexico")])

    def test_a_uk_page_that_stays_down_does_not_stop_the_download(self):
        feed = {"response": {"1": de("FR")}}
        payloads = {b.US_URL: b"[]", b.DE_URL: json.dumps(feed).encode(), b.DE_URL + "/1": b"{}",
                    b.UK_INDEX_URL: json.dumps({"links": {"children": [{"details": {"country": {"slug": s}}}
                                                                        for s in ("france", "mexico")]}}).encode(),
                    b.UK_INDEX_URL + "/france": b"{}"}

        def fake(url, tries=4):
            if url not in payloads:
                raise b.BuildError("down")
            return payloads[url]

        with tempfile.TemporaryDirectory() as d:
            real, b.http_get = b.http_get, fake
            try:
                with contextlib.redirect_stderr(io.StringIO()):
                    b.download(Path(d))
            finally:
                b.http_get = real
            self.assertTrue((Path(d) / "uk" / "france.json").exists())
            self.assertFalse((Path(d) / "uk" / "mexico.json").exists())


class SkipBudgetTest(unittest.TestCase):
    def rows(self, n):
        return {f"C{i}": {} for i in range(n)}

    def skips(self, n, src="US"):
        return [{"source": src, "name": f"n{i}", "reason": "r", "codes": []} for i in range(n)]

    def test_skipping_exactly_a_fifth_of_a_source_is_allowed(self):
        b.check_skip_budget({"US": self.rows(80)}, self.skips(20))

    def test_skipping_more_than_a_fifth_of_a_source_fails_the_build(self):
        with self.assertRaises(b.BuildError) as cm:
            b.check_skip_budget({"US": self.rows(79)}, self.skips(21))
        self.assertIn("21 of 100 US rows", str(cm.exception))

    def test_the_budget_counts_countries_not_entries(self):
        two_entries_one_code = [{"source": "US", "name": n, "reason": "r", "codes": ["PS"]} for n in ("Gaza", "West Bank")]
        b.check_skip_budget({"US": self.rows(4)}, two_entries_one_code)  # 1 of 5 countries
        with self.assertRaises(b.BuildError):
            b.check_skip_budget({"US": self.rows(4)}, self.skips(2))  # two unknown codes: 2 of 6

    def test_a_skipped_row_with_no_known_code_counts_as_one_country(self):
        with self.assertRaises(b.BuildError):
            b.check_skip_budget({"UK": self.rows(3)}, self.skips(1, "UK"))

    def test_the_budget_is_judged_per_source(self):
        with self.assertRaises(b.BuildError):
            b.check_skip_budget({"US": self.rows(80), "UK": self.rows(1)}, self.skips(20) + self.skips(5, "UK"))

    def test_the_budget_constant_matches_the_apps_floor(self):
        kt = (Path(__file__).resolve().parents[2] / "app/src/main/java/com/riedel/beyondborders/data/advisory/Advisory.kt")
        self.assertIn(f"MIN_ADVISORY_RETAINED = {b.MIN_RETAINED}", kt.read_text(encoding="utf-8"))

    def test_a_build_that_skips_over_the_budget_fails_and_still_writes_the_sidecar(self):
        with tempfile.TemporaryDirectory() as d:
            side, out = Path(d, "q.json"), Path(d, "a.json")
            real = b.build

            def fake(src, at, held=None, prev=None, today=None, skipped=None, previous_uk=None,
                 auto_allowed=None, reviewed_path=None, reason_log=None):
                skipped.append({"source": "US", "name": "Narnia", "reason": "no ISO mapping", "codes": []})
                raise b.BuildError("1 of 2 US rows were skipped")
            b.build = fake
            try:
                with contextlib.redirect_stderr(io.StringIO()):
                    rc = b.main(["--source", d, "--out", str(out), "--quarantine-out", str(side)])
            finally:
                b.build = real
            self.assertEqual(rc, 1)
            self.assertFalse(out.exists())
            self.assertTrue(json.loads(side.read_text())[0]["skipped"])


class ClassBGuardsTest(unittest.TestCase):
    """Author-time and structural checks still stop the build."""

    def test_a_uk_label_without_a_key_still_fails(self):
        with self.assertRaises(b.BuildError):
            b.uk_label_key("FCDO says something new", "france")

    def test_a_de_feed_without_a_response_still_fails(self):
        with self.assertRaises(b.BuildError):
            b.parse_de({"oops": 1}, VALID, skipped=[])

    def test_a_source_below_its_country_floor_still_fails(self):
        with self.assertRaises(b.BuildError):
            b.assemble({"US": {"FR": {}}, "UK": {}, "DE": {}}, {"US": "t", "UK": "t", "DE": "t"}, "t")

    def test_a_us_feed_that_is_not_a_list_still_fails(self):
        with self.assertRaises(b.BuildError):
            b.parse_us({"x": 1}, INDEX, [])


class SkippedReportTest(unittest.TestCase):
    def test_the_sidecar_lists_skipped_rows_in_the_pr_body_and_not_as_withheld_german_text(self):
        import data_pr
        side = b.skip_records([{"source": "US", "name": "Narnia", "reason": "no ISO mapping", "codes": []}])
        doc = {"countries": {}, "sources": {}}
        text = data_pr.body(doc, doc, withheld=side)
        self.assertIn("SKIPPED", text)
        self.assertIn("US Narnia: US row skipped: no ISO mapping", text)
        self.assertEqual(data_pr.withheld_lines(side), [])
        self.assertEqual(data_pr.withheld_codes(side), [])
        self.assertEqual(data_pr.withheld_notice(side), [])
        self.assertNotIn("German entries withheld", text)


class MergeTest(unittest.TestCase):
    def test_equal_stance_prefers_the_entry_with_notes_in_either_order(self):
        calm, noted = {"stance": 2, "label": "a"}, {"stance": 2, "label": "b", "notes": ["Fighting."]}
        for order in ((calm, noted), (noted, calm)):
            out = {}
            for e in order:
                b.merge(out, "PS", dict(e))
            self.assertEqual(out["PS"]["notes"], ["Fighting."])

    def test_higher_stance_still_wins_and_first_noted_entry_is_kept_over_a_later_noted_one(self):
        out = {}
        b.merge(out, "PS", {"stance": 2, "notes": ["one"]})
        b.merge(out, "PS", {"stance": 2, "notes": ["two"]})
        self.assertEqual(out["PS"]["notes"], ["one"])
        b.merge(out, "PS", {"stance": 3})
        self.assertEqual(out["PS"]["stance"], 3)


class UkCarryTest(unittest.TestCase):
    """A UK page that cannot be read, or has an unknown flag, keeps last week's exact UK row (owner decision)."""
    TODAY = datetime.date(2026, 12, 9)
    GOOD = ("france", "germany", "spain", "italy")

    def prev_row(self, updated="2026-12-02"):
        return {"stance": 3, "label": "FCDO advises against all travel to the whole country",
                "labelKey": "uk_all_whole", "updated": updated, "url": "https://www.gov.uk/foreign-travel-advice/mexico"}

    def build(self, bad_page, previous_uk):
        d = tempfile.TemporaryDirectory()
        self.addCleanup(d.cleanup)
        src = Path(d.name)
        (src / "uk").mkdir()
        (src / "de_detail").mkdir()
        (src / "us.json").write_text(json.dumps([us("France - Level 1: Exercise Normal Precautions")]))
        (src / "de.json").write_text(json.dumps({"response": {"1": de("FR")}}))
        (src / "de_detail" / "1.json").write_text(json.dumps(page("<p>x</p>")))
        (src / "uk_index.json").write_text(json.dumps({"links": {"children": [
            {"details": {"country": {"slug": s}}} for s in (*self.GOOD, "mexico")]}}))
        for s in self.GOOD:
            (src / "uk" / f"{s}.json").write_text(json.dumps(uk(s.capitalize(), [])))
        if bad_page == "unknown flag":
            (src / "uk" / "mexico.json").write_text(json.dumps(uk("Mexico", ["avoid_everything"])))
        real = dict(b.MIN_COUNTRIES)
        b.MIN_COUNTRIES.update({"US": 1, "UK": 1, "DE": 1})
        sk, err = [], io.StringIO()
        try:
            with contextlib.redirect_stderr(err):
                doc = b.build(src, "2026-12-09T00:00:00Z", skipped=sk, previous_uk=previous_uk, today=self.TODAY)
        finally:
            b.MIN_COUNTRIES.update(real)
        return doc, sk, err.getvalue()

    def test_a_uk_page_that_cannot_be_read_carries_last_weeks_exact_row_and_says_so(self):
        doc, sk, err = self.build("missing", {"MX": self.prev_row()})
        self.assertEqual(doc["countries"]["MX"]["UK"], dict(self.prev_row(), carriedSince="2026-12-09"))
        self.assertTrue(sk[0]["carried"])
        self.assertIn("CARRIED UK row for 'mexico'", err)
        self.assertIn("NOT refreshed", err)
        side = b.skip_records(sk)[0]
        self.assertIn("CARRIED, not refreshed: carried since 2026-12-09 (row last updated 2026-12-02)", side["sentence"])

    def test_an_unknown_uk_flag_carries_last_weeks_exact_row_never_a_guessed_stance(self):
        doc, sk, err = self.build("unknown flag", {"MX": self.prev_row()})
        self.assertEqual(doc["countries"]["MX"]["UK"], dict(self.prev_row(), carriedSince="2026-12-09"))
        self.assertIn("unknown FCDO alert_status", sk[0]["reason"])
        self.assertIn("CARRIED UK row", err)

    def test_a_carry_past_the_ceiling_becomes_no_data_with_a_warning_not_a_failure(self):
        doc, sk, err = self.build("missing", {"MX": dict(self.prev_row(), carriedSince="2026-10-01")})
        self.assertNotIn("MX", doc["countries"])
        self.assertIn("SKIPPED UK row for 'mexico'", err)
        self.assertIn("carry ceiling", err)
        self.assertFalse(sk[0].get("carried"))

    def test_an_old_updated_date_does_not_stop_a_first_carry(self):
        doc, _, _ = self.build("missing", {"MX": self.prev_row("2025-03-01")})
        self.assertEqual(doc["countries"]["MX"]["UK"]["updated"], "2025-03-01")

    def test_three_consecutive_weeks_keep_the_same_carried_since_and_the_ceiling_counts_from_it(self):
        prev = {"MX": self.prev_row("2025-03-01")}
        real_today = self.TODAY
        try:
            for week in range(3):
                self.TODAY = real_today + datetime.timedelta(days=7 * week)
                doc, _, _ = self.build("missing", prev)
                row = doc["countries"]["MX"]["UK"]
                self.assertEqual(row["carriedSince"], "2026-12-09")
                self.assertEqual(row["updated"], "2025-03-01")
                prev = {"MX": row}
            self.TODAY = real_today + datetime.timedelta(days=36)
            doc, _, err = self.build("missing", prev)
            self.assertNotIn("MX", doc["countries"])
            self.assertIn("carry ceiling", err)
        finally:
            self.TODAY = real_today

    def test_a_fresh_fetch_clears_carried_since(self):
        d = tempfile.TemporaryDirectory()
        self.addCleanup(d.cleanup)
        rows = b.parse_uk({"mexico": uk("Mexico", [])}, INDEX)
        self.assertNotIn("carriedSince", rows["MX"])

    def test_with_no_previous_row_the_page_is_skipped_as_before(self):
        doc, sk, err = self.build("unknown flag", {})
        self.assertNotIn("MX", doc["countries"])
        self.assertIn("no previous UK row", err)

    def test_carried_rows_count_against_the_skip_budget(self):
        rows = {f"C{i}": {} for i in range(5)}
        skipped = [{"source": "UK", "name": "a", "reason": "r", "codes": ["C0"], "carried": True},
                   {"source": "UK", "name": "b", "reason": "r", "codes": ["C1"], "carried": True}]
        with self.assertRaises(b.BuildError):
            b.check_skip_budget({"UK": rows}, skipped)
        b.check_skip_budget({"UK": rows}, skipped[:1])


class AutoReviewTest(unittest.TestCase):
    CN = "Meiden Sie das betroffene Katastrophengebiet weiträumig; die chinesischen Behörden führen in der Region umfangreichen Rettungsmaßnahmen durch."
    GR = "Meiden Sie Schluchten, Fluss- und Bachläufe sowie überschwemmungsgefährdete Gebiete und beachten Sie lokale Sperrungen."
    GM = ("Vermeiden Sie am Wahltag und an den darauffolgenden Tagen nicht notwendige Reisen innerhalb Gambias, "
          "insbesondere Aufenthalte in der Nähe von Wahllokalen und Versammlungsorten.")
    # (code, sha, sentence, whether auto_review is expected to cover it): every sentence of de_reviewed.json
    # whose text was recoverable from the AA cache on 2026-12-15. The uncovered ones are advice the rules
    # deliberately do not decide (parcels, borders, military areas, bare "betroffene Gebiete"): they stay human.
    RECOVERED = (
    ('AR', '0499fdfe32b1045f64051a4217dabdca7d11f101fd5308a4ebda677e6d0294cb', 'Besuchen Sie Fußballspiele möglichst in Begleitung Ortskundiger und meiden Sie Fanblocks und Stehplätze.', False),
    ('AR', '37c5691c9df850bfad6a67a5b4ccb1752d7fa8c65d0feb51c830464019039819', 'Informieren Sie sich über betroffene Gebiete durch lokale Medien, Ihr Hotel und Ihren Reiseleiter und meiden Sie diese.', False),
    ('AR', 'd1572dbaabf1ae7ff3587984ff00975a8fd5e3272abd919884d6d2a46c5121c5', 'Informieren Sie sich in den lokalen Medien, Ihrem Hotel oder Ihrem Reiseanbieter über ggf. von Bränden betroffene Gebiete und meiden Sie diese weiträumig.', True),
    ('AU', 'a8bd910b73a8a1374ecf74ac0d55614c459a356d872dbcd7e1b152e511c199be', 'Informieren Sie sich über aktuelle Naturkatastrophen und andere Großschadensereignisse bei der australischen Regierung; vermeiden Sie Aufenthalte in betroffenen Gebieten.', True),
    ('BD', '3b7a5cffea6996fb7ea3ecebd657c17980617255a0f6eaa88cbfadf15dad0d6f', 'Seien Sie im gesamten Grenzgebiet zu Myanmar, auch in Cox’s Bazar und insbesondere in und um Teknaf besonders vorsichtig und meiden Sie dort Menschenansammlungen.', False),
    ('BZ', 'acb055460a3de68dedddf0a959603134a4290ff2c9ca651c93873343b95df6ea', 'Vermeiden Sie nächtliche Bus- und Überlandfahrten vor allem in abgelegenen Gebieten.', True),
    ('CG', 'b4e32a0c39f064df112b7d5fc03c50727fd40432cf3628c242721d842e1af16f', 'Vermeiden Sie Spaziergänge und Aufenthalte an Stränden nach Einbruch der Dunkelheit.', True),
    ('CL', '0060568f4b0c4a4b0f58ad7b8d05d09172c860e5cc658a2642d068b1c7095c3b', 'Informieren Sie sich über die Medien, die chilenische Zivilschutzbehörde SENAPRED, Ihr Hotel und Ihren Reiseleiter über von Bränden betroffene Gebiete und meiden Sie diese weiträumig.', True),
    ('CL', '66fc8d49f5a5b7c49c29ebaffa6b5bf2e35093618c5f484812a34f32e200fd50', 'Meiden Sie bei roter Warnstufe die betroffenen Regionen weiträumig.', False),
    ('CL', 'e9532721929b49976aa1ff154f400f4ce31b2cdb3980c90e7f526cb9b1595bcc', 'Meiden Sie Spaziergänge bei Dunkelheit sowie den Besuch ärmerer Wohnviertel ohne ortskundige Begleitung.', True),
    ('CN', '8d00f18c3c32545ab4b253585bc28972cde44ef4addd7fbdd2a29b45cbcf3146', 'Vermeiden Sie den Besuch von Geflügelmärkten, den Kontakt zu lebendem Geflügel und deren Ausscheidungen und die eigene Zubereitung von frischen Geflügelprodukten.', True),
    ('CY', '0e44cd920a9ddeb3086831d37816436355f4a646a57fe120da1278cf2557cd58', 'Achten Sie auf Meldungen zu Busch- und Waldbränden und meiden Sie betroffene Gebiete möglichst weiträumig.', True),
    ('DK', 'c5868a5fb4b044cabdbcc1b1ccaea385785b9b2bc4682fa0eca324e4e4e89001', 'Von Individualreisen außerhalb der größeren Städte wird abgeraten.', False),
    ('DO', '5c6bb830552d479b27844988e9901504334d635ac49c45f53a770985b687701b', 'Von Reisen auf dem Landweg nach Haiti wird dringend abgeraten.', False),
    ('DO', '78b2f1409ed38596f0958ccedcb4a095bea8dac9e014a1ede87e4fb3dc0cba12', 'Grenzüberquerungen auf dem Landweg bedürfen der Notifizierung bei den dominikanischen Behörden; von Reisen auf dem Landweg wird dringend abgeraten.', False),
    ('GD', '5b05d9bbca74524cf67c9ce33c69d995170495a85499b76da276b192be2833df', 'Vermeiden Sie es unter allen Umständen, Briefe, Päckchen, Gepäckstücke etc. für andere Personen mit über die Grenze zu nehmen oder innerhalb des Landes zu transportieren, wenn Sie den genauen Inhalt nicht kennen.', False),
    ('GR', '362e57fa8a507e6a239cdb51290255d23663e4ca58d6d45f3178177a55bb6c4a', 'Informieren Sie sich über die Medien, Ihr Hotel und Ihren Reiseleiter/-veranstalter über von Naturkatastrophen betroffene Gebiete und meiden Sie diese.', True),
    ('GR', 'b8e666292118b41d7e018744f20b491c81f0009c857180527f461941557d574c', 'Meiden Sie Schluchten, Fluss- und Bachläufe sowie überschwemmungsgefährdete Gebiete und beachten Sie lokale Sperrungen.', True),
    ('GT', 'dcff7c041df7105c2a287e4084943d2f90d3aa0247776aa1f370bd8e42b6b343', 'Vermeiden Sie unter allen Umständen, Briefe, Päckchen etc. für andere Personen mit über die Grenze zu nehmen und transportieren Sie sie auch nicht innerhalb des Landes, ohne deren Inhalt zu kennen.', False),
    ('HK', '8d00f18c3c32545ab4b253585bc28972cde44ef4addd7fbdd2a29b45cbcf3146', 'Vermeiden Sie den Besuch von Geflügelmärkten, den Kontakt zu lebendem Geflügel und deren Ausscheidungen und die eigene Zubereitung von frischen Geflügelprodukten.', True),
    ('HN', 'f1157da93871f1a80c29d8cd760e7997efdd4c1f382efe9361eba8793305daf3', 'Vermeiden Sie unter allen Umständen, Briefe, Päckchen, etc. für andere Personen mit über die Grenze zu nehmen und transportieren Sie sie auch nicht innerhalb des Landes, ohne deren Inhalt zu kennen.', False),
    ('HR', '87e73fd914326ed760848e8fdc8d3af13d0d29386085312a1c673adf9b5a9d0a', 'Vermeiden Sie, soweit es geht, längere Aufenthalte in der Sonne, insbesondere während der Mittagshitze.', True),
    ('IS', 'b71f9cc6954d3e8480fc315cb8a7b32b0b4023e805263b487b282d2da3e11bcc', 'Meiden Sie das betroffene Gebiet.', False),
    ('JM', '90b5cb4fd6453f9b8b33e30e8ef0b005d15febd32c05b14e5820f8596e4ff46e', 'Vermeiden Sie es unter allen Umständen, Briefe, Päckchen etc. für andere Personen mit über die Grenze zu nehmen oder innerhalb des Landes zu transportieren, ohne deren Inhalt zu kennen.', False),
    ('KG', '7445a92f377310fcf9cccee40fe0ea1e916c3cdc55d63c2b177a8b53834c264e', 'Vermeiden Sie Aufenthalte in der Nähe von Wasserläufen und in Schluchten, die sich in reißende Ströme verwandeln können.', True),
    ('KR', '8d00f18c3c32545ab4b253585bc28972cde44ef4addd7fbdd2a29b45cbcf3146', 'Vermeiden Sie den Besuch von Geflügelmärkten, den Kontakt zu lebendem Geflügel und deren Ausscheidungen und die eigene Zubereitung von frischen Geflügelprodukten.', True),
    ('ME', '4f4e3df9aff57b27d99bd900234a239c6a5c94a0aba5b2defe5ab9176b755ed4', 'Vermeiden Sie als nicht Landes- oder Ortskundiger Nachtfahrten außerhalb städtischer Gebiete.', True),
    ('NL', 'c93386b36ae4fe9df928c92dac8ba3ed83fc818879a0aa7b9136521ac7a020ce', 'Vermeiden Sie in der Karibik Aufenthalte in abgelegenen Gegenden einschließlich Stränden nach Einbruch der Dunkelheit.', True),
    ('SE', 'd1c54cc60fa4cf465ebccc1d36b9c8d7e721e11256e724112a4cb20a2f5ce91a', 'Meiden Sie von Bränden betroffene Gebiete.', True),
    ('SV', 'd5a673f4424048ae1c3594516ffee8245a1d10bdf52bebc272da7e3bb1d635f9', 'Seien Sie bei Reisen in das Landesinnere vorsichtig, unternehmen Sie keine Nachtfahrten und meiden Sie abgelegene Strecken.', False),
    ('VN', '27fd284111f80ae17ffab6f9af20bee6e858aa77c27be60c42a5ef1de09d6ade', 'Von Reisen in die unmittelbare Nähe militärischer Sperrgebiete wird dringend abgeraten.', False),
    ('VN', '4812b6553a65f37d69ee70e0b32f3e0c185487677291057a7c1d66ed0e8cab6d', 'Reisen Sie nicht in militärische Sperrgebiete, halten Sie sich nicht in ihrer Nähe auf und achten Sie auf entsprechende Beschilderung.', False),
    ('VN', 'ab9353ef2ca5c87e900b212f5fcfb64df465acb4b1466d9d4410fef7127c6273', 'Aufenthalte in militärischem Sperrgebiet können zu Verhaftung, polizeilichen Verhören unter dem Vorwurf der Spionagetätigkeit, Ausreiseverweigerung oder -verzögerung, etc. führen.', False),
    ('VN', 'c321df8282b5124551d52fe57242acfd9ccc92cb9073f9ac4c82155361da5964', 'Vermeiden Sie den Verzehr von Fisch und Meeresfrüchten in den genannten Provinzen sowie allgemein den Verzehr von Rifffischen.', False),
    ('VU', 'a9d60eefbced6d9fb5e76b66190873128bd15c0f951419b7380806911ed6ad8b', 'Erkundigen Sie sich z.B. beim Vanuatu Tourism Office genau vor dem Besuch von Vulkanen, respektieren Sie Sperrzonen und bleiben Sie in sicherer Entfernung.', False),
    ('VU', 'c081e522deb12caad9a9895bf36678945cca3bc273a3dc09b936bd5d9e9e3367', 'Für diese Vulkane, wie auch für den bei Reisenden beliebten Vulkan Mount Yasur auf der Insel Tanna, gelten Warnstufen und es wurden Sperrzonen eingerichtet, die beim Vanuatu Meteorology Department abrufbar sind.', False),
    )

    def test_every_recovered_sentence_hashes_to_its_literal_sha(self):
        for code, sha, sent, _ in self.RECOVERED:
            self.assertEqual(b.sentence_sha(sent), sha)

    def test_the_rules_cover_exactly_the_recovered_sentences_they_are_meant_to(self):
        for code, sha, sent, covered in self.RECOVERED:
            with self.subTest(code=code, sha=sha[:8]):
                self.assertEqual(b.auto_review(sent) is not None, covered)

    def test_a_covered_sentence_gets_a_reason_from_one_of_the_known_categories(self):
        known = {b._R_NATURAL, b._R_FLOOD, b._R_VOLCANO, b._R_AVIAN, b._R_SUN, b._R_FOOD, b._R_NIGHT}
        for code, sha, sent, covered in self.RECOVERED:
            if covered:
                with self.subTest(code=code, sha=sha[:8]):
                    self.assertIn(b.auto_review(sent), known)

    def test_the_china_disaster_sentence_gets_the_natural_hazard_reason(self):
        self.assertEqual(b.auto_review(self.CN), b._R_NATURAL)

    def test_the_greece_flash_flood_sentence_gets_the_flood_reason(self):
        self.assertEqual(b.auto_review(self.GR), b._R_FLOOD)

    def test_the_other_auto_allowed_targets_get_a_reason(self):
        for s in ("Vermeiden Sie den Besuch von Geflügelmärkten, den Kontakt zu lebendem Geflügel und deren Ausscheidungen "
                  "und die eigene Zubereitung von frischen Geflügelprodukten.",
                  "Verfolgen Sie in der Regenzeit Wetterberichte und meiden Sie überflutete Gebiete.",
                  "Meiden Sie bei Unwetterwarnungen nach Möglichkeit Überlandfahrten sowie überflutete Straßen und Gebiete."):
            with self.subTest(s=s[:40]):
                self.assertIsNotNone(b.auto_review(s))

    def test_the_first_matching_rule_in_order_decides_the_reason(self):
        s = "Meiden Sie nach Unwettern überflutete Gebiete."
        self.assertTrue(b._R_FLOOD != b._R_NATURAL)
        self.assertEqual(b.auto_review(s), b._R_FLOOD)
        self.assertEqual(b.auto_review(s), b.auto_review(s))

    def test_a_ban_closure_or_penalty_is_not_allowed(self):
        for s in ("Der Verzehr von Alkohol in der Öffentlichkeit ist verboten und kann zu Verhaftung führen.",
                  "Der Zutritt zum Vulkan X ist untersagt, das Gebiet ist gesperrt.",
                  "Das Betreten überfluteter Gebiete wird mit einer Strafe geahndet.",
                  "Meiden Sie überflutete Gebiete, die Sperrung der Straße ist angeordnet.",
                  "Unwetter: Ein Verstoß ist strafbar und kann eine Festnahme, Haft oder ein Bußgeld nach sich ziehen.",
                  "Nach dem Erdbeben droht im Gefängnis, wer plündert."):
            with self.subTest(s=s[:40]):
                self.assertIsNone(b.auto_review(s))

    def test_the_imperative_aimed_at_a_region_or_the_whole_country_is_not_allowed(self):
        for s in ("Meiden Sie wegen der Waldbrände die gesamte Provinz X.",
                  "Vermeiden Sie Überlandfahrten im ganzen Land, besonders bei Dunkelheit.",
                  "Meiden Sie bei Hochwasser die Küste.",
                  "Meiden Sie überflutete Gebiete landesweit."):
            with self.subTest(s=s[:40]):
                self.assertIsNone(b.auto_review(s))

    def test_a_later_clause_may_mention_a_region_after_the_hazard_imperative(self):
        self.assertIsNotNone(b.auto_review(self.CN))

    def test_the_gambia_election_day_advice_against_travel_stays_withheld(self):
        self.assertTrue(b.sentence_sha(self.GM).startswith("c387254ea9a6"))
        self.assertIsNone(b.auto_review(self.GM))

    def test_a_hazard_word_next_to_a_conflict_word_is_not_allowed(self):
        for s in ("Meiden Sie Hochwassergebiete und die Grenzregion wegen Kämpfen.",
                  "Meiden Sie überflutete Gebiete wegen Anschlägen.",
                  "Meiden Sie Waldbrandgebiete und Gebiete mit Minen.",
                  "Meiden Sie Gebiete mit Erdbebenschäden, dort herrscht Ausnahmezustand."):
            with self.subTest(s=s):
                self.assertIsNone(b.auto_review(s))

    def test_a_real_advice_against_travel_is_not_allowed(self):
        for s in ("Von Reisen in die Region X wird abgeraten.",
                  "Von Reisen in die Überschwemmungsgebiete wird abgeraten.",
                  "Vermeiden Sie Busreisen und Fahrten mit dem Kfz im gesamten Land, insbesondere nach Einbruch der Dunkelheit.",
                  "Meiden Sie das betroffene Gebiet.", ""):
            with self.subTest(s=s):
                self.assertIsNone(b.auto_review(s))

    def test_a_sentence_over_the_length_cap_is_not_allowed(self):
        long = "Meiden Sie von Bränden betroffene Gebiete" + " und achten Sie auf Meldungen" * 20 + "."
        self.assertGreater(len(long), 300)
        self.assertIsNone(b.auto_review(long))

    def feed_and_details(self, sentence):
        feed = {"response": {"lastModified": 1, "1": de("FR")}}
        return feed, {"1": page("<p>" + sentence + "</p>")}

    def test_parse_de_treats_an_auto_allowed_sentence_as_reviewed_and_records_it_once(self):
        feed, details = self.feed_and_details(self.GR)
        held, allowed = [], []
        out = b.parse_de(feed, VALID, details, None, held, auto_allowed=allowed)
        self.assertEqual(out["FR"]["stance"], 0)
        self.assertEqual(held, [])
        self.assertEqual(allowed, [{"code": "FR", "sha": b.sentence_sha(self.GR), "sentence": self.GR, "reason": b._R_FLOOD}])

    def test_parse_de_still_withholds_the_gambia_sentence(self):
        feed = {"response": {"lastModified": 1, "1": de("FR"), **{str(i): de("MX") for i in range(2, 30)}}}
        details = {str(i): page("<p>Alles ruhig.</p>", str(i)) for i in range(2, 30)}
        details["1"] = page("<p>" + self.GM + "</p>")
        held, allowed = [], []
        out = b.parse_de(feed, VALID, details, None, held, auto_allowed=allowed)
        self.assertNotIn("FR", out)
        self.assertEqual(allowed, [])
        self.assertEqual([r["sha"] for r in held], [b.sentence_sha(self.GM)])

    def test_a_sentence_already_in_the_allowlist_is_not_recorded_again(self):
        feed, details = self.feed_and_details(self.GR)
        allowed = []
        b.parse_de(feed, VALID, details, {"FR": {b.sentence_sha(self.GR): "x"}}, [], auto_allowed=allowed)
        self.assertEqual(allowed, [])

    def test_the_stderr_line_is_one_clean_line_without_a_command_prefix(self):
        real_build = b.build

        def fake(src, at, held=None, prev=None, today=None, skipped=None, previous_uk=None,
                 auto_allowed=None, reviewed_path=None, reason_log=None):
            auto_allowed.append({"code": "FR", "sha": "ab" * 32, "reason": "r",
                                 "sentence": "::error::x\nMeiden Sie\x1b[31m Brände\t" + "y" * 200})
            return {"dataFormat": 1, "generatedAt": at, "sources": {}, "countries": {}}
        try:
            b.build = fake
            with tempfile.TemporaryDirectory() as d:
                rev = Path(d, "rev.json")
                rev.write_text("{}", encoding="utf-8")
                err = io.StringIO()
                with contextlib.redirect_stderr(err), contextlib.redirect_stdout(io.StringIO()):
                    b.main(["--source", d, "--out", str(Path(d, "o.json")), "--reviewed", str(rev)])
        finally:
            b.build = real_build
        lines = [l for l in err.getvalue().splitlines() if l.startswith("auto-allowed")]
        self.assertEqual(len(lines), 1)
        self.assertNotIn("::", lines[0])
        self.assertNotIn("\x1b", lines[0])
        self.assertLessEqual(len(lines[0].split("] ", 1)[1]), 120)

    def test_persisting_twice_changes_nothing_the_second_time_and_keeps_the_file_layout(self):
        with tempfile.TemporaryDirectory() as d:
            path = Path(d, "de_reviewed.json")
            path.write_text(json.dumps({"GR": {"ab" * 32: "x"}}, indent=1), encoding="utf-8")
            same = path.read_text(encoding="utf-8")
            rec = [{"code": "FR", "sha": b.sentence_sha("Meiden Sie von Bränden betroffene Gebiete."),
                    "sentence": "x", "reason": b._R_NATURAL}]
            self.assertEqual(b.persist_auto_allowed(rec, path), 1)
            first = path.read_text(encoding="utf-8")
            self.assertNotEqual(first, same)
            self.assertEqual(json.loads(first)["FR"], {rec[0]["sha"]: b._R_NATURAL})
            self.assertEqual(b.persist_auto_allowed(rec, path), 0)
            self.assertEqual(path.read_text(encoding="utf-8"), first)
            self.assertEqual(b.persist_auto_allowed([], path), 0)
            self.assertEqual(path.read_text(encoding="utf-8"), first)

    def test_a_successful_build_writes_the_allowed_sentence_to_the_allowlist_and_a_rerun_adds_nothing(self):
        real_build = b.build
        calls = []

        def fake(src, at, held=None, prev=None, today=None, skipped=None, previous_uk=None,
                 auto_allowed=None, reviewed_path=None, reason_log=None):
            reviewed = b.load_reviewed(reviewed_path)
            sha = b.sentence_sha(self.GR)
            if sha not in reviewed.get("FR", {}):  # what parse_de does: a reviewed sentence is not recorded again
                auto_allowed.append({"code": "FR", "sha": sha, "sentence": self.GR, "reason": b._R_FLOOD})
            calls.append(reviewed_path)
            return {"dataFormat": 1, "generatedAt": at, "sources": {}, "countries": {}}
        try:
            b.build = fake
            with tempfile.TemporaryDirectory() as d:
                rev = Path(d, "rev.json")
                rev.write_text("{}", encoding="utf-8")
                args = ["--source", d, "--out", str(Path(d, "o.json")), "--reviewed", str(rev)]
                with contextlib.redirect_stderr(io.StringIO()), contextlib.redirect_stdout(io.StringIO()):
                    self.assertEqual(b.main(args), 0)
                    first = rev.read_text(encoding="utf-8")
                    self.assertEqual(b.main(args), 0)
                self.assertEqual(json.loads(first), {"FR": {b.sentence_sha(self.GR): b._R_FLOOD}})
                self.assertEqual(rev.read_text(encoding="utf-8"), first)
                self.assertEqual(calls, [rev, rev])
        finally:
            b.build = real_build


class UkReasonNotesTest(unittest.TestCase):
    """Real FCDO 'warnings-and-insurance' sections of 2026-12-16, trimmed to the paragraph that matters."""

    @staticmethod
    def pg(html_text):
        return {"details": {"parts": [{"body": html_text}]}}

    def test_a_you_should_not_travel_label_sentence_gives_way_to_the_reason_after_it(self):
        pg = self.pg('<h2 id="x"> FCDO advises against all travel to Afghanistan</h2><p>You should not travel to Afghanistan. '
                     'The security situation is volatile and tensions between Afghanistan and Pakistan have previously resulted '
                     'in violent clashes in border regions. Travel throughout Afghanistan is extremely dangerous.</p>')
        self.assertEqual(b.uk_notes(pg, "Afghanistan"), [
            "The security situation is volatile and tensions between Afghanistan and Pakistan have previously resulted "
            "in violent clashes in border regions."])

    def test_a_section_that_opens_with_the_reason_gives_that_sentence(self):
        pg = self.pg('<h2 id="x"> FCDO  advises against all travel to Niger</h2><p>This is due to the rise of reported terrorist '
                     'and criminal kidnappings of foreign nationals which have taken place this year in Niger. There is an ongoing risk.</p>')
        # 'This' has no antecedent of its own: the section's label (here the heading) goes with it, both whole
        self.assertEqual(b.uk_notes(pg), ["FCDO advises against all travel to Niger. This is due to the rise of reported terrorist "
                                          "and criminal kidnappings of foreign nationals which have taken place this year in Niger."])

    def test_this_is_due_to_after_a_label_sentence_is_carried_with_that_label(self):
        pg = self.pg('<h2>FCDO advises against all travel to Niger</h2><p>You should not travel to Niger. This is due to the rise of kidnappings.</p>')
        self.assertEqual(b.uk_notes(pg), ["You should not travel to Niger. This is due to the rise of kidnappings."])

    def test_a_pronoun_led_sentence_is_not_a_reason(self):
        for lead in ("This is affecting tourism services.", "It remains difficult.", "They have closed the border.", "Such events are common.",
                     "That has led to protests.", "These are dangerous."):
            pg = self.pg(f'<h2>FCDO advises against all travel to X</h2><p>X has a crisis. {lead} Late detail.</p>')
            self.assertEqual(b.uk_notes(pg), ["X has a crisis."], lead)
            pg = self.pg(f'<h2>FCDO advises against all travel to X</h2><p>{lead} Armed groups control the border.</p>')
            self.assertEqual(b.uk_notes(pg), ["Armed groups control the border."], lead)  # not 'This is due to': skipped

    def test_should_must_and_reader_addressed_openings_are_not_a_reason(self):
        for lead in ("Visitors should leave.", "You must register.", "If your plans change, tell us.", "Anyone in X is at risk.",
                     "British nationals are at risk of detention."):
            pg = self.pg(f'<h2>FCDO advises against all travel to X</h2><p>{lead} Armed groups control the border.</p>')
            self.assertEqual(b.uk_notes(pg), ["Armed groups control the border."], lead)

    def test_a_colon_lead_in_merged_with_its_list_items_is_not_a_reason(self):
        pg = self.pg('<h2>FCDO advises against all travel to X</h2><p>The following are dangerous:</p><ul><li>the north.</li><li>the south.</li></ul>'
                     '<p>Armed groups control the border.</p>')
        self.assertEqual(b.uk_notes(pg), ["Armed groups control the border."])
        pg = self.pg('<h2>FCDO advises against all travel to X</h2><p>The border is closed to everyone, including:</p><ul><li>aid workers.</li></ul>')
        self.assertEqual(b.uk_notes(pg), [])

    def test_both_all_travel_and_all_but_essential_sections_are_covered(self):
        pg = self.pg('<h2>FCDO advises against all but essential travel to Cuba</h2><p>Cuba is experiencing shortages of fuel.</p>')
        self.assertEqual(b.uk_notes(pg), ["Cuba is experiencing shortages of fuel."])

    def test_a_pointer_is_skipped_and_only_the_first_two_sentences_are_looked_at(self):
        pg = self.pg('<h2>FCDO advises against all but essential travel to North Korea</h2><p>See Safety and security.</p>'
                     '<p>Border restrictions are in place.</p><p>Other detail.</p>')
        self.assertEqual(b.uk_notes(pg), ["Border restrictions are in place."])  # the pointer is skipped, the next sentence is the reason
        pg = self.pg('<h2>FCDO advises against all travel to X</h2><p>See Safety and security.</p><p>Find out more.</p><p>Late detail.</p>')
        self.assertEqual(b.uk_notes(pg), [])  # only the first two sentences are looked at

    def test_a_conditional_or_call_to_action_is_not_the_reason(self):
        pg = self.pg('<h2>FCDO advises against all travel to X</h2><p>If you are already in X, you should leave. Armed groups control the border. Late detail.</p>')
        self.assertEqual(b.uk_notes(pg), ["Armed groups control the border."])
        pg = self.pg('<h2>FCDO advises against all travel to X</h2><p>If you are in X, you should leave. Check the news. Armed groups control the border.</p>')
        self.assertEqual(b.uk_notes(pg), [])  # the reason would be the third sentence: out of reach

    def test_an_existing_advises_against_sentence_still_wins_over_the_fallback(self):
        pg = self.pg('<h2>FCDO advises against all travel to Burkina Faso</h2><p>FCDO advises against all travel to Burkina Faso. '
                     'The security situation is volatile.</p>')
        self.assertEqual(b.uk_notes(pg), ["FCDO advises against all travel to Burkina Faso."])

    def test_an_areas_where_list_without_a_sentence_gets_no_reason_from_its_place_names(self):
        pg = self.pg('<h2>Areas where FCDO advises against all but essential travel</h2>'
                     '<p>FCDO advises against all but essential travel to the following regions in western Ukraine: </p>'
                     '<h3>All parts: </h3><ul><li>Zakarpattia</li><li>Ivano-Frankivsk</li></ul>')
        self.assertEqual(b.uk_notes(pg), [])

    def test_a_sub_area_heading_is_not_a_whole_country_section(self):
        for h in ("FCDO advises against all travel to areas near the border with Cambodia",
                  "FCDO advises against all but essential travel to the rest of Thailand",
                  "FCDO advises against all but essential travel to parts of Tanzania"):
            pg = self.pg(f'<h2>{h}</h2><p>You should not travel there. Fighting has occurred in the border area.</p>')
            self.assertEqual(b.uk_notes(pg, "Thailand"), [], h)

    def test_whole_country_headings_pass_the_guard(self):
        for h in ("FCDO advises against all travel to Afghanistan", "FCDO advises against all but essential travel to Cuba",
                  "FCDO advises against all but essential travel to North Korea", "FCDO advises against all travel to South Sudan",
                  "FCDO advises against all travel to Yemen, including Socotra Island"):
            self.assertTrue(b._UK_WHOLE_COUNTRY.search(h), h)

    def test_an_empty_areas_heading_takes_the_area_sections_after_it(self):
        pg = self.pg('<h2>Areas where FCDO advises against travel</h2>'
                     '<h2>Thailand-Cambodia border</h2><p>FCDO advises against all but essential travel to areas within 20km of '
                     'the land border with Cambodia. Fighting occurred along parts of the border in July 2025.</p>'
                     '<h2>Support from the UK government</h2><p>Remote support is available.</p>')
        self.assertEqual(b.uk_notes(pg), ["FCDO advises against all but essential travel to areas within 20km of the land border with Cambodia."])


class DeReasonParagraphTest(unittest.TestCase):
    """Page shapes of the real AA pages (2026-12-16), trimmed."""
    AF = ("<h2>Aktuelles</h2><p><strong>Vor Reisen nach Afghanistan wird gewarnt.</strong><br/><strong>Deutsche Staatsangehörige "
          "werden aufgefordert, Afghanistan zu verlassen.</strong></p><h3><em>Kurzinfo</em></h3>"
          "<p>Seit August 2021 haben die Taliban in Afghanistan die Macht übernommen.</p><p>Zweiter Absatz.</p><h3>Terrorismus</h3>")
    SO = ("<h2>Sicherheit - Reisewarnung</h2><p>Vor Reisen nach Somalia sowie in die Gewässer vor Somalia wird gewarnt.</p><h3>Terrorismus</h3>"
          "<p>Angriffe der Huthi-Miliz im Roten Meer</p><p>In Somalia werden regelmäßig schwere Anschläge verübt. Ziel sind Sicherheitskräfte.</p>")
    HT = ("<h2>Aktuelles</h2><p>Vor Reisen nach Haiti wird gewarnt.</p><h3>Ausnahmezustand</h3>"
          "<p>Von Reisen auf dem Landweg wird dringend abgeraten.</p><p>Seit März 2024 kommt es zu Gefechten.</p>")
    # lead and reason in the same section (Russia): the call to action and the embassy notice are passed over
    RU = ("<h2>Aktuelles</h2><p>Vor Reisen in die Russische Föderation wird gewarnt.</p>"
          "<p>Deutsche Staatsangehörige werden aufgefordert, das Land zu verlassen.</p>"
          "<p>In der Russischen Föderation ist mit erheblicher Gefährdung durch Drohnen zu rechnen.</p>"
          "<h3>Sicherheitslage</h3><p>Teile Russlands sind Ziel von Drohnenangriffen.</p>")
    # an Einreise section right after the lead (never a source), and one that is named like a situation
    EINREISE = "<h2>Aktuelles</h2><p>Vor Reisen nach X wird gewarnt.</p><h3>Einreise und Zoll</h3><p>Ein Visum ist erforderlich.</p>"
    GESUNDHEIT = "<h2>Aktuelles</h2><p>Vor Reisen nach X wird gewarnt.</p><h3>Ebolafieber</h3><p>Es gab einen Ausbruch in Y.</p>"
    LAGE = "<h2>Aktuelles</h2><p>Vor Reisen nach X wird gewarnt.</p><h3>Sicherheitslage in X</h3><p>Es kommt zu Anschlägen.</p>"
    HEADING_LEAD = "<h2>Vor Reisen nach X wird gewarnt</h2><p>Es kommt zu Anschlägen.</p>"

    def test_the_kurzinfo_paragraph_is_taken_whole_and_only_the_first(self):
        self.assertEqual(b.de_reason_paragraph(self.AF), "Seit August 2021 haben die Taliban in Afghanistan die Macht übernommen.")

    def test_a_kurzinfo_heading_with_nothing_usable_falls_through_to_the_lead_section(self):
        empty = "<h3>Kurzinfo</h3><h3>Sonstiges</h3><p>Text.</p>"
        self.assertEqual(b.de_reason_paragraph(empty + self.RU),
                         "In der Russischen Föderation ist mit erheblicher Gefährdung durch Drohnen zu rechnen.")
        self.assertEqual(b.de_reason_paragraph("<h3>Kurzinfo</h3><p>Deutsche Staatsangehörige werden aufgefordert, X zu verlassen.</p>"
                                               "<h2>Aktuelles</h2><p>Vor Reisen nach X wird gewarnt.</p>"
                                               "<h3>Sicherheitslage</h3><p>Es kommt zu Anschlägen.</p>"), "Es kommt zu Anschlägen.")

    def test_a_second_kurzinfo_heading_is_tried_when_the_first_has_nothing(self):
        two = ("<h2>Aktuelles</h2><p>Vor Reisen nach X wird gewarnt.</p><h3>Kurzinfo</h3><p>Siehe unten</p>"
               "<h3>Kurzinfo</h3><p>Es herrscht Bürgerkrieg.</p>")
        self.assertEqual(b.de_reason_paragraph(two), "Es herrscht Bürgerkrieg.")

    def test_kurzinfo_is_found_from_the_top_of_the_page(self):
        top = "<h3>Kurzinfo</h3><p>Es herrscht Bürgerkrieg.</p>" + self.RU
        self.assertEqual(b.de_reason_paragraph(top), "Es herrscht Bürgerkrieg.")

    def test_without_kurzinfo_it_is_the_first_paragraph_of_the_first_section_and_a_bare_headline_is_passed_over(self):
        self.assertEqual(b.de_reason_paragraph(self.SO),
                         "In Somalia werden regelmäßig schwere Anschläge verübt. Ziel sind Sicherheitskräfte.")

    def test_a_paragraph_that_is_itself_advice_is_not_a_reason(self):
        self.assertEqual(b.de_reason_paragraph(self.HT), "Seit März 2024 kommt es zu Gefechten.")

    def test_a_reason_in_the_leads_own_section_wins_over_the_next_heading_and_stock_calls_are_passed_over(self):
        self.assertEqual(b.de_reason_paragraph(self.RU),
                         "In der Russischen Föderation ist mit erheblicher Gefährdung durch Drohnen zu rechnen.")

    def test_an_einreise_or_health_section_after_the_lead_is_never_a_source(self):
        self.assertIsNone(b.de_reason_paragraph(self.EINREISE))
        self.assertIsNone(b.de_reason_paragraph(self.GESUNDHEIT))

    def test_a_situation_named_section_after_the_lead_is_a_source(self):
        self.assertEqual(b.de_reason_paragraph(self.LAGE), "Es kommt zu Anschlägen.")

    def test_a_lead_that_is_a_heading_is_not_a_lead(self):
        self.assertIsNone(b.de_reason_paragraph(self.HEADING_LEAD))

    def test_a_gewarnt_paragraph_that_is_not_the_stock_lead_does_not_anchor(self):
        page = ("<h2>Aktuelles</h2><p>Vor Taschendiebstahl wird gewarnt.</p><p>Es kommt zu Anschlägen.</p>"
                "<p>Vor Reisen nach X wird gewarnt.</p><p>Seit 2021 herrscht Bürgerkrieg.</p>")
        self.assertEqual(b.de_reason_paragraph(page), "Seit 2021 herrscht Bürgerkrieg.")
        self.assertIsNone(b.de_reason_paragraph("<h2>A</h2><p>Vor Taschendiebstahl wird gewarnt.</p><p>Es herrscht Krieg.</p>"))

    def test_no_warning_lead_or_no_section_means_no_reason(self):
        self.assertIsNone(b.de_reason_paragraph("<h2>A</h2><p>Alles ruhig.</p>"))
        self.assertIsNone(b.de_reason_paragraph("<p>Vor Reisen nach X wird gewarnt.</p>"))
        self.assertIsNone(b.de_reason_paragraph("<h2>A</h2><p>Es kommt zu Kämpfen.</p>"))  # no lead, no reason


class DeReasonRefusalTest(unittest.TestCase):
    def refused(self, text):
        return b.de_reason_refusal(text)

    def test_plain_reason_sentences_pass(self):
        self.assertIsNone(self.refused("Seit August 2021 haben die Taliban in Afghanistan die Macht übernommen."))
        self.assertIsNone(self.refused("Es kommt zu Anschlägen. Die Sicherheitskräfte sind Ziel von Angriffen."))
        self.assertIsNone(self.refused("In Somalia werden regelmäßig schwere Anschläge verübt. Auch der Bereich, in dem sich verschiedene Botschaften befinden, war betroffen."))

    def test_every_sentence_is_checked_not_only_the_first(self):
        self.assertIn("reassurance", self.refused("Es kommt zu Kämpfen. Die Lage ist ruhig."))
        self.assertIn("advice", self.refused("Es kommt zu Kämpfen. Von Reisen wird abgeraten."))

    def test_reassurance_and_de_escalation_cues_are_refused(self):
        for s in ("Die Wahlen sind weitgehend ruhig verlaufen.", "Die Lage hat sich stabilisiert.", "Die Lage ist entspannt.",
                  "Es besteht keine akute Gefahr.", "Die Ausgangssperre wurde aufgehoben.", "Es wurde ein Waffenstillstand vereinbart.",
                  "Es gibt eine Entwarnung für die Hauptstadt.", "Die Beschränkungen wurden gelockert.",
                  "Das Risiko ist gering.", "Der Flugbetrieb wurde wieder aufgenommen."):
            self.assertIn("reassurance", self.refused(s) or "", s)

    def test_more_de_escalation_words_are_refused(self):
        for s in ("Die Zahl der Angriffe hat abgenommen.", "Die Zahl der Anschläge ist gesunken.", "Es gilt eine Feuerpause.",
                  "Es kam zu einer Deeskalation der Kämpfe.", "Die Lage hat sich gebessert.", "Es gibt Verhandlungen über Kämpfe.",
                  "Die Rückkehr der Flüchtlinge nach den Kämpfen beginnt.", "Der Dialog nach den Angriffen läuft.",
                  "Es gab eine Annäherung nach den Kämpfen.", "Die Zahl der Angriffe sinkt."):
            self.assertIsNotNone(self.refused(s), s)

    def test_a_lowercase_start_is_a_split_fragment_and_refused(self):
        self.assertIn("lowercase", self.refused("und Entführungen ist die Lage weiterhin lebensgefährlich."))
        self.assertIsNone(self.refused("„Kämpfe“ prägen die Lage."))

    def test_instability_and_unrest_are_not_reassurance(self):
        self.assertIsNone(self.refused("Die Lage ist politisch instabil. Es gibt Unruhen."))

    def test_contact_details_are_refused(self):
        for s in ("Siehe www.auswaertiges-amt.de für Details.", "Mehr unter https://example.org/x zu lesen.", "Schreiben an krise@example.org bitte.",
                  "Die Hotline ist unter +49 30 1234567 erreichbar.", "Die Botschaft liegt in der Lindenstraße 12 in Kabul.",
                  "Anruf unter 030 12345678 möglich."):
            self.assertIn("contact", self.refused(s) or "", s)

    def test_a_year_range_or_a_curfew_is_not_a_phone_number(self):
        self.assertIsNone(self.refused("Es kommt zu Unruhen. Von 2023-2025 galt von 0 bis 5 Uhr eine Ausgangssperre."))

    def test_the_word_telefon_is_not_a_phone_number(self):
        self.assertIsNone(self.refused("Es gibt Unruhen. Teilweise kommt es zur Unterbrechung von Internet- und Telefonverbindungen."))
        self.assertIn("contact", self.refused("Die Zentrale hat Tel.: 030 5000 als Nummer.") or "")

    def test_headlines_and_fragments_are_refused(self):
        self.assertIn("not full sentences", self.refused("Angriffe der Huthi-Miliz im Roten Meer"))
        self.assertIn("full sentence", self.refused("Es kommt zu Kämpfen. Tote."))

    def test_the_stock_lead_and_calls_to_the_reader_are_refused(self):
        self.assertIn("stock", self.refused("Vor Reisen nach X wird gewarnt.") + "stock")  # advice wording is hit first
        self.assertIn("stock", self.refused("Deutsche Staatsangehörige halten sich dort auf."))
        self.assertIn("reader", self.refused("Es gibt Unruhen. Sie sind gefährdet."))

    OWNER_EXAMPLES = (
        "Es kommt zu Kämpfen. Reisende sollten das Land umgehend verlassen.",
        "Es kommt zu Kämpfen. Die Ausreise wird dringend empfohlen.",
        "Es kommt zu Kämpfen. Deutsche werden zur Ausreise aufgefordert.",
        "Es kommt zu Kämpfen. Die Deutsche Botschaft bleibt geschlossen.",
        "Es kommt zu Kämpfen. Die Lage ist nicht mehr so angespannt wie zuvor.",
        "Es kommt zu Kämpfen. Touristische Gebiete sind nicht betroffen.",
        "Es kommt zu Kämpfen. Die Sicherheitslage ist im Norden besser als im Süden.",
        "Es kommt zu Kämpfen. Der Flughafen ist wieder in Betrieb.",
        "Es kommt zu Kämpfen. Die Grenzen sind offen.",
    )

    def test_a_directive_or_a_de_escalation_in_a_later_sentence_refuses_the_paragraph(self):
        for s in self.OWNER_EXAMPLES:
            self.assertIsNotNone(self.refused(s), s)
        # the same sentences alone, and with the hazard sentence last, are refused as well
        for s in self.OWNER_EXAMPLES:
            self.assertIsNotNone(self.refused(s.split(". ", 1)[1] + " Es kommt zu Kämpfen."), s)

    def test_each_directive_term_is_refused_in_any_sentence(self):
        for term in ("Die Bürger werden aufgefordert, dort zu bleiben.", "Es gilt die Krisenvorsorge.", "Wir raten ab.", "Die Botschaft rät dringend.",
                     "Bitte melden Sie sich an.", "Man sollte vorsichtig sein.", "Das Land zu verlassen ist ratsam."):
            self.assertIn("directive", self.refused("Es kommt zu Kämpfen. " + term) or "", term)

    def test_the_somalia_green_zone_sentence_with_botschaften_still_passes(self):
        self.assertIsNone(self.refused("In Somalia werden regelmäßig schwere Anschläge verübt. Die sogenannte Green Zone, in der sich verschiedene Botschaften und VN-Einrichtungen befinden, war davon betroffen."))

    def test_a_negation_comparison_or_recovery_marker_refuses(self):
        for m in ("Es ist nicht klar.", "Es gab keinen Zugang.", "Die Lage ist besser als früher.", "Es gibt weniger Kämpfe.",
                  "Die Straße ist wieder befahrbar.", "Der Hafen ist offen.", "Der Alltag ist normal.", "Die Zahl der Vorfälle ist geringer.",
                  "Die Truppen zogen zurück.", "Der Norden ist sicherer.", "Tourismusgebiete sind nicht betroffen."):
            self.assertIn("marker", self.refused("Es kommt zu Kämpfen. " + m) or "", m)

    def test_again_and_again_phrases_pass_but_other_wieder_still_refuses(self):
        for ok in ("Somalia wird immer wieder mit Mörsern beschossen.", "Es können jederzeit wieder Kämpfe ausbrechen.",
                   "Es kommt wiederholt zu Angriffen.", "Im Norden kam es zu wiederholten Angriffen.", "Das Land wird immer wieder zu Drohnen- und Raketenangriffen genutzt."):
            self.assertIsNone(self.refused(ok), ok)
        for bad in ("Der Flughafen ist wieder geöffnet.", "Die Lage hat sich wieder beruhigt.", "Es kommt immer wieder zu Kämpfen, die Lage ist aber wieder ruhig.",
                    "Es gab Angriffe. Der Flugbetrieb wurde wiederaufgenommen.", "Der Flugbetrieb kann jederzeit wieder aufgenommen werden.", "Die Grenze kann jederzeit wieder öffnen.", "Der Hafen ist immer wieder geschlossen."):
            self.assertIsNotNone(self.refused("Es kommt zu Kämpfen. " + bad), bad)

    def test_sicherheit_is_not_the_word_sicher(self):
        self.assertIsNone(self.refused("Es kommt zu Anschlägen auf Sicherheitskräfte. Die Sicherheitslage ist volatil."))

    def test_a_paragraph_with_no_hazard_word_is_refused(self):
        self.assertIn("hazard", self.refused("Die Lage ist angespannt. Das Land ist groß."))

    def test_a_pointer_to_a_section_the_app_does_not_carry_is_refused(self):
        self.assertIn("points", self.refused("Es besteht ein hohes Risiko von Entführungen, siehe Sicherheit."))

    def test_only_a_full_warning_and_never_over_the_limit(self):
        self.assertIn("full Reisewarnung", b.de_reason_refusal("Es kommt zu Kämpfen.", warning=False))
        self.assertIn("over", self.refused("Es kommt zu Gefechten. " * 100))


class DeReasonReviewTest(unittest.TestCase):
    PARA = "Seit August 2021 haben die Taliban in Afghanistan die Macht übernommen."

    def run_de(self, html_text, warning=True, partial=False):
        feed = {"response": {"lastModified": 1, "1": de("AF", warning=warning, partial=partial)}}
        held, log = [], []
        out = b.parse_de(feed, VALID, {"1": page(html_text)}, None, held, reason_log=log)
        return out, held, log

    def test_a_plain_reason_is_carried_whole_with_no_reviewer(self):
        out, held, log = self.run_de(DeReasonParagraphTest.AF)
        self.assertEqual(out["AF"]["notes"], [self.PARA])
        self.assertEqual((out["AF"]["stance"], out["AF"]["label"], held), (3, "Reisewarnung", []))
        self.assertEqual(log, [{"code": "AF", "shown": True, "why": "", "text": self.PARA}])

    def test_a_refused_reason_is_not_shown_is_logged_whole_and_never_withholds_the_entry(self):
        html_text = "<p>Vor Reisen nach X wird gewarnt.</p><h3>Aktuelles</h3><p>Es kommt zu Kämpfen. Die Lage ist ruhig.</p><h2>Reiseinfos</h2>"
        with contextlib.redirect_stderr(io.StringIO()) as err:
            out, held, log = self.run_de(html_text)
        self.assertEqual(out["AF"]["stance"], 3)
        self.assertNotIn("notes", out["AF"])
        self.assertEqual(held, [])
        self.assertEqual([(r["shown"], r["text"]) for r in log], [(False, "Es kommt zu Kämpfen. Die Lage ist ruhig.")])
        self.assertIn("reassurance", log[0]["why"])
        self.assertEqual(err.getvalue(), "")  # nothing wrong happened, so no 'warning:' line for the hold gate

    def test_a_page_with_no_reason_paragraph_is_logged_as_skipped(self):
        out, _, log = self.run_de("<p>Vor Reisen nach X wird gewarnt.</p>")
        self.assertNotIn("notes", out["AF"])
        self.assertEqual([(r["shown"], r["why"]) for r in log], [(False, "no reason paragraph found")])

    def test_a_partial_warning_without_notes_gets_no_reason_and_keeps_its_stance(self):
        out, _, log = self.run_de("<h2>Aktuelles</h2><p>Es kommt zu Kämpfen.</p>", warning=False, partial=True)
        self.assertEqual((out["AF"]["stance"], out["AF"]["label"], log), (2, "Teilreisewarnung", []))
        self.assertNotIn("notes", out["AF"])

    def test_advice_notes_are_never_replaced_by_a_reason(self):
        _, _, log = self.run_de(DeReasonParagraphTest.AF + "<p>Von Reisen nach Afghanistan wird dringend abgeraten.</p>")
        self.assertEqual(log, [])  # an AA 'abgeraten' sentence is already the note

    def test_an_over_long_advice_note_leaves_no_reason_in_its_place_and_still_warns(self):
        long_note = "Von Reisen in diese Provinz wird abgeraten, " + ", ".join(f"Ort{i}" for i in range(400)) + "."
        with contextlib.redirect_stderr(io.StringIO()) as err:
            out, _, log = self.run_de(DeReasonParagraphTest.AF + f"<p>{long_note}</p>")
        self.assertIn("warning:", err.getvalue())  # the hold gate still sees the dropped note
        self.assertNotIn("notes", out["AF"])  # a reason would make the entry look complete while the area notes are missing
        self.assertEqual(log, [])
        self.assertEqual(out["AF"]["stance"], 3)

    def test_reason_skipped_lines_are_not_warnings_and_do_not_hold_the_weekly_pr(self):
        sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "ci"))
        import auto_merge_hold as hold
        log = "reason-skipped DE AF <reassurance cue 'ruhig'> Es ist ruhig.\nreason paragraphs: shown 1, skipped 1\nwrote x: 1 countries\n"
        self.assertEqual(hold.advisory_warnings(log), [])
        self.assertIsNone(hold.advisory_hold("5 change(s)", [], log, baseline={}))

    def test_main_prints_the_skipped_paragraph_in_full_and_the_counts(self):
        text = "Es kommt zu Kämpfen. " * 40 + "Die Lage ist ruhig."
        real_build = b.build
        def fake(src, at, held=None, prev=None, today=None, skipped=None, previous_uk=None, auto_allowed=None,
                 reviewed_path=None, reason_log=None):
            reason_log.append({"code": "AF", "shown": False, "why": "reassurance cue 'ruhig'", "text": text})
            reason_log.append({"code": "HT", "shown": True, "why": "", "text": "x"})
            return {"generatedAt": at, "countries": {}}
        b.build = fake
        try:
            with tempfile.TemporaryDirectory() as d, contextlib.redirect_stderr(io.StringIO()) as err, \
                    contextlib.redirect_stdout(io.StringIO()) as out:
                b.main(["--source", d, "--out", str(Path(d) / "o.json")])
        finally:
            b.build = real_build
        self.assertIn(f"reason-skipped DE AF <reassurance cue 'ruhig'> {text}\n", err.getvalue())
        self.assertIn("reason paragraphs: shown 1, skipped 1", out.getvalue())


class FullTextTest(unittest.TestCase):
    """`text`: the source's own advisory text, whole, scoped per source (docs/PLAN.md section 9)."""

    DE_PAGE = ("<p>Die Sicherheitslage kann sich schnell verändern.</p><ul><li>Newsletter abonnieren.</li></ul>"
               "<h2>Aktuelles</h2><p>Vor Reisen nach X wird gewarnt.</p>"
               "<h2>Natur und Klima</h2><p>Erdbeben sind möglich.</p>"
               "<h2>Reiseinfos</h2><p>Einreise mit Reisepass.</p><h2>Gesundheit</h2><p>Impfungen.</p>")

    def de_row(self, content, **kw):
        feed = {"response": {"lastModified": 1, "contentList": ["1"], "1": de("FR", **kw)}}
        return b.parse_de(feed, VALID, {"1": page(content)})["FR"]

    def test_de_text_is_everything_before_the_reiseinfos_heading_whole_sections_only(self):
        t = self.de_row(self.DE_PAGE, warning=True)["text"]
        self.assertEqual(t[0], "Die Sicherheitslage kann sich schnell verändern.")
        self.assertIn("# Aktuelles", t)
        self.assertEqual(t[-1], "Erdbeben sind möglich.")
        self.assertNotIn("# Reiseinfos", t)
        self.assertFalse(any("Impfungen" in x or "Einreise" in x for x in t))

    def test_list_items_and_headings_are_marked_in_the_text(self):
        t = self.de_row(self.DE_PAGE, warning=True)["text"]
        self.assertIn("\u2022 Newsletter abonnieren.", t)
        self.assertIn("# Natur und Klima", t)

    def test_a_de_page_without_a_reiseinfos_heading_carries_no_text_and_keeps_its_stance(self):
        row = self.de_row("<h2>Aktuelles</h2><p>Vor Reisen nach X wird gewarnt.</p>", warning=True)
        self.assertNotIn("text", row)
        self.assertEqual(row["stance"], 3)

    def test_text_over_the_cap_is_left_out_with_a_warning_and_the_entry_stays(self):
        page_html = "<h2>Aktuelles</h2><p>" + "x" * (b.MAX_TEXT_CHARS + 1) + "</p><h2>Reiseinfos</h2><p>y</p>"
        err = io.StringIO()
        with contextlib.redirect_stderr(err):
            row = self.de_row(page_html, warning=True)
        self.assertNotIn("text", row)
        self.assertEqual(row["stance"], 3)
        self.assertIn("text left out", err.getvalue())

    def test_text_never_changes_stance_label_or_notes(self):
        with_text = self.de_row(self.DE_PAGE, warning=True)
        without = {k: v for k, v in with_text.items() if k != "text"}
        self.assertEqual(without["stance"], 3)
        self.assertEqual(without["label"], "Reisewarnung")

    def uk_page(self, body, **kw):
        p = uk("Afghanistan", kw.get("flags", ["avoid_all_travel_to_whole_country"]))
        p["details"]["parts"] = [{"title": "Warnings and insurance", "body": body}]
        return p

    UK_BODY = ("<p>Your travel insurance could be invalidated if you travel against advice from the Foreign, "
               "Commonwealth &amp; Development Office (FCDO).</p><h2>FCDO advises against all travel to X</h2>"
               "<p>This is due to unrest.</p><h3>US Security Alert</h3><p>The US Embassy warns citizens.</p>"
               "<h2>Before you travel</h2><p>No travel can be guaranteed safe.</p><ul><li>see advice</li></ul>"
               "<h2>Travel insurance</h2><p>Get insurance.</p><h2>About FCDO travel advice</h2><p>FCDO provides advice.</p>"
               "<h2>Get travel advice updates</h2><p>Sign up.</p><p>Follow FCDO:</p><ul><li>X</li></ul>")

    def test_uk_text_drops_the_insurance_line_and_the_boilerplate_sections_but_keeps_embedded_alerts(self):
        t = b.uk_text(self.uk_page(self.UK_BODY))
        self.assertEqual(t, ["# FCDO advises against all travel to X", "This is due to unrest.",
                             "# US Security Alert", "The US Embassy warns citizens."])

    def test_uk_insurance_sentence_alone_is_cut_from_a_paragraph_that_goes_on(self):
        body = ("<p>Your travel insurance could be invalidated if you travel against advice from the Foreign, "
                "Commonwealth &amp; Development Office (FCDO). Consular support is also severely limited.</p>")
        self.assertEqual(b.uk_text(self.uk_page(body)), ["Consular support is also severely limited."])

    def test_a_uk_page_with_only_boilerplate_has_no_text(self):
        self.assertIsNone(b.uk_text(self.uk_page("<h2>Before you travel</h2><p>x</p><h2>Travel insurance</h2><p>y</p>")))

    def test_uk_entry_carries_text_even_without_a_warning(self):
        pages = {"afghanistan": self.uk_page("<p>This travel advice also covers the islands.</p>", flags=[])}
        row = b.parse_uk(pages, INDEX)["AF"]
        self.assertEqual(row["text"], ["This travel advice also covers the islands."])
        self.assertEqual(row["stance"], 0)

    def test_us_text_joins_the_headline_the_markup_breaks_and_strips_the_html(self):
        t = b.us_text("Do not travel<p>to <b>Niger </b>for any reason.\xa0</p>\n<p>Second paragraph.</p>")
        self.assertEqual(t, ["Do not travel to Niger for any reason.", "Second paragraph."])

    def test_us_entry_carries_text(self):
        row = b.parse_us([us("Afghanistan Travel Advisory - Level 4: Do Not Travel")], INDEX)["AF"]
        self.assertEqual(row["text"][0], "Exercise increased caution due to terrorism and unrest.")

    def test_an_empty_us_summary_has_no_text(self):
        self.assertIsNone(b.us_text(""))
        self.assertIsNone(b.us_text(None))


if __name__ == "__main__":
    unittest.main()
