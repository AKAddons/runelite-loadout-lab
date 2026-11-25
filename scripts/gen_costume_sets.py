#!/usr/bin/env python3
"""Regenerate src/main/resources/com/ll/data/costume-sets.tsv.

The POH costume room stores gear in sets, and an Ultimate Ironman cannot
take a piece out before the entire set has been deposited (wiki: Costume
room, Ultimate Ironman Mode). The "Costume room: full sets only" setting
needs to know which pieces make a set (field report 2026-11-24: partial
blessed d'hide sets were being suggested to a UIM).

Source: the "Set / Pieces" tables on the wiki's storage pages. Only
NAMES are taken from the wiki - the plugin matches them against its own
gear corpus, so no numeric id ever comes from wiki text.

The wiki's Pieces column mixes pieces a set NEEDS with pieces that stand
in for each other (platelegs or plateskirt, a trimmed or untrimmed skill
cape, every max cape variant). The two are told apart by equip slot: a
set needs one piece per slot it covers, and pieces sharing a slot are
alternatives. Sets covering a single slot are skipped - always complete.

The toy box is left out on purpose: its page lists holiday items one per
row, none of them gear a set would be built from.

Usage: python3 scripts/gen_costume_sets.py [--dry-run]

Exit code is the gate: non-zero when a page yields no sets, the total is
suspiciously small, two sets share a name, or a piece name is not in the
gear corpus and not in NOT_GEAR below.
"""
import argparse
import gzip
import json
import os
import re
import sys
import time
import urllib.parse
import urllib.request

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DATA = os.path.join(REPO, "src/main/resources/com/ll/data")
OUT = os.path.join(DATA, "costume-sets.tsv")
API = "https://oldschool.runescape.wiki/api.php"
UA = {"User-Agent": "loadout-lab costume sets (RuneLite plugin data generator)"}

PAGES = ["Armour case space", "Magic wardrobe space", "Cape rack space", "Treasure chest space",
         "Fancy dress box space"]
EXPECTED_MIN_SETS = 100

# Pieces the gear corpus does not hold. The plugin cannot see them by
# name, so they are dropped from their set (treated as present) - listing
# one here is a deliberate "this is fine", not a silence for a typo.
NOT_GEAR = {"Desert camo top", "Desert camo legs", "Jungle camo top", "Jungle camo legs", "Polar camo top",
            "Polar camo legs", "Wood camo top", "Wood camo legs"}
# Wiki link titles the corpus spells differently.
RENAMES = {"Woodcut. cape(t)": "Woodcutting cape"}
# Corpus slots that are wrong for grouping (the trousers are legs).
SLOT_FIXES = {"storm cruiser's trousers": "legs"}

PIECE = re.compile(r"\{\{\s*plinkp?\s*\|([^|}]+)", re.I)
LINK = re.compile(r"\[\[([^\]|#]+)(?:#[^\]|]*)?(?:\|([^\]]*))?\]\]")


def wikitext(title):
    url = API + "?" + urllib.parse.urlencode({
        "action": "parse", "page": title, "prop": "wikitext", "format": "json", "formatversion": 2,
        "redirects": 1})
    with urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=60) as r:
        return json.load(r)["parse"]["wikitext"]


def sets_of(text):
    """(set name, [piece names]) for every row of every Set/Pieces table."""
    rows = []
    for table in re.findall(r"\{\|.*?\n\|\}", text, re.S):
        header = table.split("\n|-", 1)[0]
        if "Pieces" not in header and "Items" not in header:
            continue
        for row in table.split("\n|-")[1:]:
            cells = [c.strip() for c in re.split(r"\n[|!]", "\n" + row.strip("\n")) if c.strip()]
            if len(cells) < 2:
                continue
            link = LINK.search(cells[0])
            name = (link.group(2) or link.group(1)) if link else re.sub(r"'''?", "", cells[0])
            pieces = []
            for piece in PIECE.findall(cells[1]):
                piece = piece.strip().replace("_", " ")
                if piece not in pieces:
                    pieces.append(piece)
            if pieces:
                rows.append((name.strip(), pieces))
    return rows


def corpus_name(piece, slots):
    """The corpus spelling of a wiki piece title, lower case, or None.

    A title the corpus lacks is retried without its #anchor and then
    without its trailing bracket: "Agility cape(t)" and "Hat of the Eye
    (blue)" are corpus VERSIONS of "Agility cape" and "Hat of the Eye".
    """
    piece = RENAMES.get(piece, piece)
    for candidate in (piece, piece.split("#")[0], re.sub(r"\s*\([^)]*\)$", "", piece.split("#")[0])):
        if candidate.lower() in slots:
            return candidate.lower()
    return None


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--dry-run", action="store_true")
    args = ap.parse_args()

    with gzip.open(os.path.join(DATA, "gear_prices.json.gz"), "rt", encoding="utf-8") as f:
        slots = {row["name"].lower(): row["slot"] for row in json.load(f)}
    slots.update(SLOT_FIXES)

    lines, names, unresolved, failed = [], set(), [], False
    for page in PAGES:
        found = sets_of(wikitext(page))
        kept = 0
        if not found:
            print(f"ERROR: no Set/Pieces rows parsed from {page}")
            failed = True
        for name, pieces in found:
            by_slot = {}
            for piece in pieces:
                known = corpus_name(piece, slots)
                if known is None:
                    if piece not in NOT_GEAR and len(pieces) > 1:
                        unresolved.append((page, name, piece))
                    continue
                group = by_slot.setdefault(slots[known], [])
                if known not in group:
                    group.append(known)
            if len(by_slot) < 2:
                continue
            if name in names:
                print(f"ERROR: two sets named '{name}'")
                failed = True
            names.add(name)
            lines.append("	".join([name] + ["|".join(group) for group in by_slot.values()]))
            kept += 1
        print(f"{page}: {len(found)} rows, {kept} sets covering two or more slots")
        time.sleep(1)

    for page, name, piece in unresolved:
        print(f"  UNRESOLVED: '{piece}' in '{name}' ({page})")
    if len(lines) < EXPECTED_MIN_SETS:
        print(f"ERROR: only {len(lines)} sets - expected at least {EXPECTED_MIN_SETS}")
        failed = True
    if unresolved or failed:
        return 1
    if args.dry_run:
        print(f"dry run: {len(lines)} sets, nothing written")
        return 0
    with open(OUT, "w", encoding="utf-8", newline="\n") as f:
        f.write("# Generated by scripts/gen_costume_sets.py - do not edit by hand.\n")
        f.write("# Data: OSRS Wiki costume room storage pages (CC BY-NC-SA 3.0). Names only;\n")
        f.write("# the plugin resolves them against its gear corpus.\n")
        f.write("# Columns: <set name>\\t<piece name>\\t<piece name>...\n")
        for line in lines:
            f.write(line + "\n")
    print(f"wrote {len(lines)} sets to {OUT}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
