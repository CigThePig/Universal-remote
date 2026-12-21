"""Build a small, offline English title index from CC0 Wikidata statements."""
import xml.etree.ElementTree as ET
import re
import sys
import unicodedata
import urllib.parse
import urllib.request
from collections import defaultdict
from pathlib import Path

QUERY = """
SELECT ?id ?name ?type ?date WHERE {
  ?work wdt:P1874 ?id .
  ?work rdfs:label ?name . FILTER (LANG(?name) = "en")
  OPTIONAL { ?work wdt:P31 ?type }
  OPTIONAL { ?work (wdt:P577|wdt:P580) ?date }
}
"""
KINDS = {
    **dict.fromkeys(["Q5398426", "Q1259759", "Q117467246", "Q63952888", "Q98701476"], "Series"),
    **dict.fromkeys(["Q11424", "Q506240", "Q202866", "Q20650540"], "Film"),
    "Q1261214": "Special",
}
IGNORE = {"Q21191270", "Q3464665", "Q61220733", "Q482994", "Q21198342", "Q7725634"}
TARGET = Path("app/src/main/assets/netflix.tsv")


def compact(rows):
    entries = defaultdict(lambda: (set(), set()))
    for row in rows:
        ident = row["id"]
        name = " ".join(row["name"].split())
        if not re.fullmatch(r"[1-9][0-9]{4,8}", ident) or not 1 <= len(name) <= 140:
            continue
        if any(unicodedata.category(c).startswith("C") for c in name):
            continue
        kinds, dates = entries[ident, name]
        kinds.add(row["type"].split("/")[-1])
        if re.match(r"^(19|20)[0-9]{2}-", row["date"]):
            dates.add(row["date"][:4])
    out = set()
    for (ident, name), (kinds, dates) in entries.items():
        if kinds & IGNORE:
            continue
        types = {KINDS[k] for k in kinds if k in KINDS}
        kind = types.pop() if len(types) == 1 else "Title"
        year = min(dates, default="-")
        out.add(f"{ident}\t{year}\t{kind}\t{name}\n")
    return sorted(out)


def records(stream):
    for _, node in ET.iterparse(stream):
        if node.tag.endswith("}result"):
            row = {"type": "", "date": ""}
            row.update({child.attrib["name"]: child[0].text or "" for child in node})
            yield row
            node.clear()


if __name__ == "__main__":
    url = "https://query.wikidata.org/sparql?" + urllib.parse.urlencode(dict(query=QUERY, format="xml"))
    req = urllib.request.Request(url, headers={
        "User-Agent": "UniversalRemoteCatalog/1.0 (https://github.com/CigThePig/Universal-remote)",
        "Accept": "application/sparql-results+xml",
    })
    with urllib.request.urlopen(req, timeout=80) as response:
        lines = compact(records(response))
    if len(lines) < 5000 or not any("80057281\t" in line and "Stranger Things" in line for line in lines):
        sys.exit("Index incomplete, keeping previous snapshot")
    TARGET.parent.mkdir(parents=True, exist_ok=True)
    TARGET.write_text("".join(lines), encoding="utf-8")
    print(f"{len(lines):,} title records")
