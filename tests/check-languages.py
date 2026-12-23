"""Check all language resources, formatting arguments, and adaptive launcher art."""
import html
import json
from pathlib import Path
import re
import xml.etree.ElementTree as ET

main = Path(__file__).resolve().parents[1] / "android/app/src/main"
res = main / "res"
android = "{http://schemas.android.com/apk/res/android}"
languages = {"en", "hy", "ru", "uk", "kk"}

app = ET.parse(main / "AndroidManifest.xml").find("application")
assert app.get(android + "localeConfig") == "@xml/locales"
assert {x.get(android + "name") for x in ET.parse(res / "xml/locales.xml").getroot()} == languages

def strings(lang):
    folder = "values" if lang == "en" else "values-" + lang
    nodes = ET.parse(res / folder / "messages.xml").findall("string")
    table = {s.get("name"): (s.text or "").strip() for s in nodes}
    assert len(table) == len(nodes) and all(table.values()), lang
    return table

def args(text):
    return sorted(re.findall(r"%\d+\$[sd]", text))

base = strings("en")
for lang in sorted(languages - {"en"}):
    localized = strings(lang)
    assert localized.keys() == base.keys(), (lang, localized.keys() ^ base.keys())
    for key, source in base.items():
        assert args(source) == args(localized[key]), (lang, key)

page = (main / "assets/exchange.html").read_text(encoding="utf-8")
assert len(page.encode()) <= 65536
assert set(re.findall(r'<option value="([a-z]+)"[^>]*>', page)) == languages
assert "const codes=['hy','ru','uk','kk']" in page
catalog = json.loads(re.search(r"^const catalog=(.*);$", page, re.M)[1])
for source, row in catalog.items():
    assert len(row) == len(languages) - 1 and all(v.strip() for v in row), source
    assert all(v.count("{n}") == source.count("{n}") for v in row), source
for text in re.findall(r'<(?:label\b[^>]*|summary|h2)>([^<]+)<', page) + re.findall(r'placeholder="([^"]+)"', page):
    assert html.unescape(text) in catalog, text
for key in ("headline", "sub", "saveText", "how", "pick", "share", "skip", "privacy"):
    body = re.search(r'id="' + key + r'"[^>]*>(.*?)</(?:p|h1|button|span)>', page)[1]
    text = html.unescape(re.sub(r"<[^>]*>", "", body)).strip()
    assert text in catalog, (key, text)

assert app.get(android + "icon") == app.get(android + "roundIcon") == "@mipmap/twinwave"
icons = list(res.glob("mipmap-*/twinwave.xml"))
assert icons and any(ET.parse(f).find("monochrome") is not None for f in icons)
for icon in icons:
    root = ET.parse(icon).getroot()
    assert root.tag == "adaptive-icon"
    for layer, asset in (("foreground", "waves"), ("background", "wave_field")):
        assert root.find(layer).get(android + "drawable") == "@drawable/" + asset
field = ET.parse(res / "drawable/wave_field.xml").getroot()
assert field.get(android + "shape") == "rectangle" and field.find("corners") is None
for key in ("startColor", "centerColor", "endColor"):
    value = field.find("gradient").get(android + key)
    assert re.fullmatch(r"#[0-9a-fA-F]{6}", value) and value.upper() != "#FFFFFF"
print(f"{len(languages)} languages, {len(base)} Android and {len(catalog)} web messages, adaptive icon OK")
