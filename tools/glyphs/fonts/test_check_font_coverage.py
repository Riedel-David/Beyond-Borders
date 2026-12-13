import json, os, sys, tempfile, unittest
sys.path.insert(0, os.path.dirname(__file__))
import check_font_coverage as c


class CoverageTest(unittest.TestCase):
    def test_collects_xml_values_and_json_values_but_not_json_keys(self):
        with tempfile.TemporaryDirectory() as d:
            os.makedirs(f"{d}/res/values-ru"); os.makedirs(f"{d}/assets/x")
            open(f"{d}/res/values-ru/strings.xml", "w", encoding="utf-8").write(
                '<resources><string name="k">Привет \\u2192 ё</string></resources>')
            json.dump({"ключ": ["Ʒ", {"n": "ạ"}], "n": 5}, open(f"{d}/assets/x/a.json", "w", encoding="utf-8"), ensure_ascii=False)
            got = c.app_chars(d)
        self.assertTrue({"П", "→", "ё", "Ʒ", "ạ"} <= got)
        self.assertNotIn("л", got - set("Привет"))  # "ключ" is a key: л appears only there
        self.assertNotIn(" ", got)

    def test_missing_reports_characters_absent_from_the_cmap(self):
        self.assertEqual(c.missing({"a", "ж", "→"}, {ord("a"): "a", 0x2192: "x"}), ["ж"])

    def test_real_fonts_cover_every_displayed_character(self):
        try:
            import fontTools  # noqa: F401
        except ImportError:
            self.skipTest("fontTools not installed")
        main = os.path.abspath(os.path.join(os.path.dirname(__file__), "../../../app/src/main"))
        self.assertEqual(c.main([main]), 0)


if __name__ == "__main__":
    unittest.main()
