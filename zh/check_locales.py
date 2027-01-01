"""Validate declared Android UI locales, or overlay their versioned XML on a clean upstream checkout."""
import argparse
from collections import Counter
from pathlib import Path
import re
import shutil
import xml.etree.ElementTree as ET

NS = "{http://schemas.android.com/apk/res/android}"
CONFIG = "xml/mesh_locales.xml"
# values-zh is the established Simplified Chinese fallback; Hant is matched by
# Android's script-aware selection for regions including TW, HK and MO (minSdk 26).
FOLDERS = {
    "en": "values", "zh-Hans": "values-zh", "zh-Hant": "values-b+zh+Hant",
    "ja": "values-ja", "ko": "values-ko", "es": "values-es",
    "pt-BR": "values-pt-rBR", "de": "values-de",
}
TAGS = {"string", "string-array", "plurals"}
FORMAT = re.compile(r"%(?:(\d+)\$)?([-#+ 0,(<]*)(\d+)?(\.\d+)?([a-zA-Z%])")
PLURALS = {"en": {"one", "other"}, "zh-Hans": {"other"}, "zh-Hant": {"other"},
           "ja": {"other"}, "ko": {"other"}, "de": {"one", "other"},
           "es": {"one","other"}, "pt-BR": {"one","other"}}


def format_signature(s):
    pos = 0
    last = None
    auto = 1
    tokens = []
    for m in re.finditer("%", s):
        if m.start() < pos:
            continue
        token = FORMAT.match(s, m.start())
        if not token:
            raise ValueError(f"invalid or unescaped percent at {s!r}")
        pos = token.end()
        index, flags, width, precision, conversion = token.groups()
        if conversion in ("%", "n"):
            tokens.append((0, conversion, flags, width or "", precision or ""))
            continue
        if "<" in flags:
            if last is None or index:
                raise ValueError(f"invalid reused argument: {s!r}")
            i = last
        elif index:
            i = int(index)
        else:
            i = auto
            auto += 1
        last = i
        tokens.append((i, conversion, flags.replace("<",""), width or "", precision or ""))
    return Counter(tokens)


def catalog(folder):
    data = {}
    nontranslated = set()
    for path in sorted(folder.glob("*.xml")):
        for item in ET.parse(path).getroot():
            if item.tag not in TAGS:
                continue
            key = (item.tag, item.attrib["name"])
            if key in data or key in nontranslated:
                raise ValueError(f"{folder.name}: duplicate {key}")
            if item.get("translatable", "true") == "false":
                nontranslated.add(key)
                continue
            formatted = item.get("formatted", "true") != "false"
            if item.tag == "string":
                forms = {"": "".join(item.itertext())}
            else:
                forms = {}
                for i, elem in enumerate(item):
                    form = str(i) if item.tag == "string-array" else elem.attrib["quantity"]
                    if elem.tag != "item" or form in forms:
                        raise ValueError(f"{folder.name}: duplicate or invalid {key} form {form}")
                    forms[form] = "".join(elem.itertext())
            if not forms or any(not s.strip() for s in forms.values()):
                raise ValueError(f"{folder.name}: empty {key}")
            data[key] = (formatted, forms)
    return data, nontranslated


def validate(res):
    config = ET.parse(res / CONFIG).getroot()
    codes = [item.get(NS + "name") for item in config]
    if config.tag != "locale-config" or codes != list(FOLDERS):
        raise ValueError(f"unexpected app locales: {codes}")
    app = ET.parse(res.parent / "AndroidManifest.xml").getroot().find("application")
    if app is None or app.get(NS + "localeConfig") != "@xml/mesh_locales":
        raise ValueError("locale list is not registered in the manifest")
    base, reserved = catalog(res / "values")
    for tag, name in FOLDERS.items():
        loc, excluded = catalog(res / name)
        if loc.keys() != base.keys():
            raise ValueError(f"{tag}: missing {base.keys()-loc.keys()}; extra {loc.keys()-base.keys()}")
        if tag != "en" and (excluded or loc.keys() & reserved):
            raise ValueError(f"{tag}: do not translate machine constants: {excluded | (loc.keys() & reserved)}")
        for key, (fmt, forms) in loc.items():
            basefmt, source = base[key]
            if fmt != basefmt:
                raise ValueError(f"{tag}: formatted attribute changed in {key}")
            if key[0] == "plurals":
                if "other" not in forms or not PLURALS[tag] <= forms.keys():
                    raise ValueError(f"{tag}: missing plural category in {key}")
            elif forms.keys() != source.keys():
                raise ValueError(f"{tag}: array shape mismatch in {key}")
            if fmt:
                for form, text in forms.items():
                    original = source[form] if form in source else source["other"]
                    if format_signature(text) != format_signature(original):
                        raise ValueError(f"{tag}: argument mismatch in {key} [{form}]")
    return len(base), sum(len(e[1]) for e in base.values())


def overlay(source, target):
    if source.resolve() == target.resolve():
        raise ValueError("source and target must be distinct")
    for code, folder in FOLDERS.items():
        if code == "en":
            continue  # The pinned upstream and the UI overlay supply base resources.
        dest = target / folder
        dest.mkdir(parents=True, exist_ok=True)
        for path in (source / folder).glob("*.xml"):
            shutil.copyfile(path, dest / path.name)
    (target / "xml").mkdir(parents=True, exist_ok=True)
    shutil.copyfile(source / CONFIG, target / CONFIG)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--overlay", nargs=2, metavar=("SOURCE_RES", "TARGET_RES"), type=Path)
    args = parser.parse_args()
    if args.overlay:
        overlay(*args.overlay)
    else:
        keys, strings = validate(Path("android/src/main/res"))
        print(f"{len(FOLDERS)} locales × {keys} translatable keys ({strings} text entries each) verified.")
