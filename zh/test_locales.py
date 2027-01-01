"""Run directly: python zh/test_locales.py (no device, SDK or dependencies required)."""
import shutil
from pathlib import Path
import tempfile
import unittest
import xml.etree.ElementTree as ET

from check_locales import CONFIG, FOLDERS, NS, catalog, format_signature, overlay, validate


class LocaleContractTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.res = Path(self.tmp.name) / "main" / "res"
        (self.res / "xml").mkdir(parents=True)
        manifest = ET.Element("manifest")
        ET.SubElement(manifest, "application", {NS+"localeConfig":"@xml/mesh_locales"})
        ET.ElementTree(manifest).write(self.res.parent/"AndroidManifest.xml", encoding="utf-8")
        conf = ET.Element("locale-config")
        for tag in FOLDERS:
            ET.SubElement(conf, "locale", {NS + "name": tag})
        ET.ElementTree(conf).write(self.res / CONFIG, encoding="utf-8")
        for folder in FOLDERS.values():
            (self.res / folder).mkdir()
            (self.res / folder / "sample.xml").write_text(
                '<resources><string name="name">%1$s %2$d</string>'
                '<string-array name="labels"><item>First</item><item>Next</item></string-array></resources>',
                encoding="utf-8")

    def mutate(self, old, new):
        p = self.res / "values-de/sample.xml"
        content = p.read_text(encoding="utf-8")
        self.assertIn(old, content)
        p.write_text(content.replace(old, new), encoding="utf-8")

    def test_reorder_allowed_but_type_precision_and_arity_preserved(self):
        self.assertEqual(format_signature("%1$s · %2$.1f"), format_signature("%2$.1f – %1$s"))
        self.assertEqual(format_signature("%s %d"), format_signature("%1$s %2$d"))
        self.assertNotEqual(format_signature("%1$d"), format_signature("%1$s"))
        self.assertNotEqual(format_signature("%.1f"), format_signature("%.2f"))
        self.assertNotEqual(format_signature("%1$s %<s"), format_signature("%1$s %2$s"))
        self.assertEqual(format_signature("%% %s"), format_signature("%1$s %%"))
        with self.assertRaises(ValueError):
            format_signature("75%")

    def test_declared_locales_are_fully_covered(self):
        self.mutate("%1$s %2$d", "%2$d / %1$s")
        self.assertEqual(validate(self.res), (2, 3))

    def test_changed_formatter_rejected(self):
        self.mutate("%2$d", "%2$s")
        with self.assertRaisesRegex(ValueError, "argument mismatch"):
            validate(self.res)

    def test_machine_values_cannot_be_localized(self):
        self.mutate("</resources>", '<string name="protocol" translatable="false">listed</string></resources>')
        with self.assertRaisesRegex(ValueError, "machine constants"):
            validate(self.res)

    def test_array_ordering_contract(self):
        self.mutate("<item>Next</item>", "")
        with self.assertRaisesRegex(ValueError, "array shape"):
            validate(self.res)

    def test_fallback_cannot_hide_a_missing_key(self):
        self.mutate('name="name"', 'name="typo"')
        with self.assertRaisesRegex(ValueError, "missing"):
            validate(self.res)

    def test_native_plural_categories_and_formats(self):
        for tag, folder in FOLDERS.items():
            forms = "" if tag in ["ja","ko","zh-Hant","zh-Hans"] else '<item quantity="one">%d unit</item>'
            (self.res / folder / "counts.xml").write_text(
                '<resources><plurals name="units">'+forms+'<item quantity="other">%d units</item></plurals></resources>', encoding="utf-8")
        self.assertEqual(validate(self.res), (3, 5))
        p = self.res / "values-ja/counts.xml"
        p.write_text(p.read_text(encoding="utf8").replace("%d","%s"), encoding="utf8")
        with self.assertRaisesRegex(ValueError, "argument mismatch"):
            validate(self.res)

    def test_rebuild_overlay_is_idempotent(self):
        dest = self.res.parent.parent / "upstream"
        overlay(self.res, dest)
        overlay(self.res, dest)
        self.assertEqual((dest / CONFIG).read_bytes(), (self.res / CONFIG).read_bytes())
        self.assertFalse((dest / "values").exists())
        for n in list(FOLDERS.values())[1:]:
            self.assertEqual((dest/n/"sample.xml").read_bytes(), (self.res/n/"sample.xml").read_bytes())
            self.assertFalse((dest/n/n).exists())


if __name__ == "__main__":
    unittest.main()
