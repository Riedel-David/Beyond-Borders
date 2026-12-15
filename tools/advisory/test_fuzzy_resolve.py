import json
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import build_advisory as b

PLACES = json.loads((Path(__file__).resolve().parents[2] / "app/src/main/assets/places.json").read_text(encoding="utf-8"))
INDEX = b.name_index(PLACES)


def without(name):
    """The index as if the place were not spelled that way, so the fallback has to find it by similarity."""
    return {k: v for k, v in INDEX.items() if k != b.norm(name)}


class FuzzyResolve(unittest.TestCase):
    def test_a_one_letter_variant_of_a_long_name_maps_to_its_only_neighbour(self):
        self.assertEqual(b.fuzzy_resolve("Pitcairn Island", INDEX), (["PN"], "pitcairn islands"))
        self.assertEqual(b.fuzzy_resolve("Republic of Congo", INDEX), (["CG"], "republic of the congo"))

    def test_filler_words_do_not_count(self):
        self.assertEqual(b.fuzzy_resolve("South Georgia and the South Sandwich Islands", without("South Georgia and the South Sandwich Islands"))[0], ["GS"])

    def test_sibling_territories_are_never_merged(self):
        for name in ["Guinea", "Papua New Guinea", "Equatorial Guinea", "Guinea-Bissau", "Sudan", "South Sudan", "Congo",
                     "Democratic Republic of the Congo", "Dominica", "Dominican Republic", "Niger", "Nigeria", "Samoa",
                     "American Samoa", "North Korea", "South Korea", "Korea"]:
            with self.subTest(name):
                self.assertEqual(b.fuzzy_resolve(name, without(name)), ([], None))

    def test_a_name_in_the_index_is_left_to_resolve(self):
        # fuzzy_resolve only ever runs after resolve() came back empty, but a near name must not beat it
        self.assertEqual(b.resolve("Nigeria", INDEX, {}), ["NG"])

    def test_no_place_name_maps_to_a_different_place_by_similarity(self):
        wrong = []
        for p in PLACES:
            codes, place = b.fuzzy_resolve(p["name"], without(p["name"]))
            if codes:
                wrong.append((p["name"], place))
        self.assertEqual(wrong, [])

    def test_a_one_letter_typo_never_maps_to_the_wrong_place(self):
        for p in PLACES:
            n = b.norm(p["name"])
            if len(n) < b.FUZZY_MIN_LEN:
                continue
            codes, _ = b.fuzzy_resolve(n[:5] + n[6:], INDEX)
            self.assertIn(codes, ([], [p["code"]]), p["name"])

    def test_two_equally_close_places_map_to_neither(self):
        idx = {"alphaland north": ["AA"], "alphaland nortx": ["AB"]}
        self.assertEqual(b.fuzzy_resolve("alphaland nortg", idx), ([], None))

    def test_a_marker_word_in_the_difference_blocks_the_match(self):
        self.assertEqual(b.fuzzy_resolve("Abcdefgh Islands North", {"abcdefgh islands": ["XX"]}), ([], None))
        self.assertEqual(b.fuzzy_resolve("Abcdefghij Islands", {"abcdefghij islands": ["XX"]}), (["XX"], "abcdefghij islands"))

    def test_virgin_and_us_tokens_block_a_match_to_the_sibling_territory(self):
        base = "abcdefghijklmnopqrstuvwxyzabcdefghijklmnopqrstuvwxyz islands"
        idx = {base: ["XX"]}
        for blocked in ("virgin", "u s"):
            with self.subTest(blocked):
                self.assertEqual(b.fuzzy_resolve(f"{base} {blocked}", idx), ([], None))
        self.assertEqual(b.fuzzy_resolve(f"{base} vargin", idx), (["XX"], base))  # same shape, not a marker

    def test_the_set_of_near_neighbour_place_pairs_is_the_one_the_threshold_was_reviewed_against(self):
        # FUZZY_MIN sits above every pair here. A new pair at >= 0.85 means the threshold or FUZZY_MARKERS
        # needs another look: update this set only after that review.
        import difflib
        names = sorted(INDEX)
        close = set()
        for i, x in enumerate(names):
            for y in names[i + 1:]:
                if difflib.SequenceMatcher(None, " ".join(b._fuzzy_tokens(x)), " ".join(b._fuzzy_tokens(y))).ratio() >= 0.85:
                    close.add((x, y))
        self.assertEqual(close, {("aland islands", "falkland islands"), ("australia", "austria"),
                                 ("iceland", "ireland")})
        self.assertLess(max(difflib.SequenceMatcher(None, x, y).ratio() for x, y in close), b.FUZZY_MIN)

    def test_short_names_and_names_with_digits_are_not_guessed(self):
        self.assertEqual(b.fuzzy_resolve("Mexic", {"mexico": ["MX"]}), ([], None))
        self.assertEqual(b.fuzzy_resolve("Level 4 Zone", {"level 3 zone": ["XX"]}), ([], None))


class ResolveOrGuess(unittest.TestCase):
    def test_a_guess_is_logged_as_a_build_warning(self):
        import contextlib
        import io
        err = io.StringIO()
        with contextlib.redirect_stderr(err):
            self.assertEqual(b.resolve_or_guess("Pitcairn Island", INDEX, {}, "UK", "UK_ALIASES"), ["PN"])
        self.assertTrue(err.getvalue().startswith("warning: AUTO-MAPPED UK name 'Pitcairn Island'"))

    def test_an_alias_or_exact_name_logs_nothing(self):
        import contextlib
        import io
        err = io.StringIO()
        with contextlib.redirect_stderr(err):
            self.assertEqual(b.resolve_or_guess("Turkey", INDEX, b.US_ALIASES, "US", "US_ALIASES"), ["TR"])
            self.assertEqual(b.resolve_or_guess("Nigeria", INDEX, {}, "US", "US_ALIASES"), ["NG"])
            self.assertEqual(b.resolve_or_guess("Atlantis Republic", INDEX, {}, "US", "US_ALIASES"), [])
        self.assertEqual(err.getvalue(), "")

    def test_parse_us_maps_a_renamed_row_instead_of_skipping_it(self):
        feed = [{"Title": "Pitcairn Island - Level 2: Exercise Increased Caution", "Link": "https://x/y",
                 "Updated": "2026-01-02T00:00:00Z"}]
        skipped = []
        import contextlib
        import io
        with contextlib.redirect_stderr(io.StringIO()):
            out = b.parse_us(feed, INDEX, skipped)
        self.assertEqual(list(out), ["PN"])
        self.assertEqual(skipped, [])

    def _unmapped_row_log(self, parse, data):
        import contextlib
        import io
        err, skipped = io.StringIO(), []
        with contextlib.redirect_stderr(err):
            out = parse(data, INDEX, skipped)
        return out, skipped, err.getvalue()

    def test_a_malformed_us_row_is_skipped_without_a_guess(self):
        feed = [{"Title": "Pitcairn Island - Level 2: Exercise Increased Caution", "Updated": "2026-01-02T00:00:00Z"}]  # no Link
        out, skipped, log = self._unmapped_row_log(b.parse_us, feed)
        self.assertEqual(out, {})
        self.assertEqual(len(skipped), 1)
        self.assertNotIn("AUTO-MAPPED", log)
        self.assertIn("SKIPPED", log)

    def test_a_malformed_uk_page_is_skipped_without_a_guess(self):
        page = {"title": "Pitcairn Island", "details": {"country": {"name": "Pitcairn Island"}, "alert_status": []}}  # no date
        out, skipped, log = self._unmapped_row_log(b.parse_uk, {"pitcairn-island": page})
        self.assertEqual(out, {})
        self.assertEqual(len(skipped), 1)
        self.assertNotIn("AUTO-MAPPED", log)
        self.assertIn("SKIPPED", log)


if __name__ == "__main__":
    unittest.main()
