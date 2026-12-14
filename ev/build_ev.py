#!/usr/bin/env python3
"""MTG Pack Odds — EV builder.

Fetches Scryfall printings for each set family, classifies them, matches the
published odds outcomes (data/<set>.json) to printing pools, and computes
per-pack / per-box expected value from Scryfall prices (TCGplayer market).

Honesty rules (same as the app):
- An outcome is priced only when its probability is known (pct, a parseable
  pctText like "25%" / "1 in 6 packs", or it is the sole outcome of its slot)
  AND its category matches a concrete printing pool.
- If the JSON states a pool size, the matched pool must be within tolerance.
- Everything else is reported as unpriced; per-pack coverage is published so
  the app can label partial EV as partial.
Output: data-ev/<code>.json, copied into the app assets as ev/<code>.json.
"""
import json, os, re, sys, time, urllib.request, urllib.parse

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DATA = os.path.join(ROOT, "data")
CACHE = os.path.join(ROOT, "ev", "cache")
OUT = os.path.join(ROOT, "data-ev")
os.makedirs(CACHE, exist_ok=True)
os.makedirs(OUT, exist_ok=True)

UA = {"User-Agent": "MtgPackOdds-EV/1.0 (personal project)"}

# Scryfall companion sets whose pools appear in the odds data.
COMPANIONS = {
    "fra": ["frc", "spg"], "trk": ["trc", "sds", "spg"], "fdn": ["spg", "j25"],
    "otj": ["otp", "big", "spg"], "mom": ["mul"], "woe": ["wot"], "ltr": ["ltc"],
    "stx": ["sta", "c21"], "dmu": ["dmc"], "neo": ["nec"], "snc": ["ncc"],
    "afr": ["afc"], "khm": ["khc"], "vow": ["voc"], "znr": ["znc"],
    "nau": ["nac", "spg"], "lci": ["spg"], "mh3": ["spg"], "dsk": ["spg"],
    "blb": ["spg"], "fin": ["fic"], "eoe": ["spg"], "mkm": ["spg"],
    "sos": ["soc"], "one": ["spg"],
}
COMMANDER_SET = {
    "fra": "frc", "trk": "trc", "dmu": "dmc", "neo": "nec", "snc": "ncc",
    "afr": "afc", "khm": "khc", "vow": "voc", "znr": "znc", "ltr": "ltc",
    "fin": "fic", "sos": "soc", "nau": "nac", "stx": "c21",
}
SCOPE_KEYWORDS = [
    ("mystical archive", "sta"), ("multiverse legends", "mul"),
    ("breaking news", "otp"), ("big score", "big"),
    ("enchanting tales", "wot"), ("special guests", "spg"),
    ("stardates", "sds"),
]


def fetch_set(code):
    path = os.path.join(CACHE, code + ".json")
    if os.path.exists(path):
        return json.load(open(path))
    cards, url = [], "https://api.scryfall.com/cards/search?" + urllib.parse.urlencode(
        {"q": f"set:{code}", "unique": "prints"})
    while url:
        try:
            # NOTE: urllib gets HTTP 400 from Scryfall in this sandbox; curl works.
            import subprocess
            r = subprocess.run(["curl", "-s", "--max-time", "30", "-A",
                                "MtgPackOdds-EV/1.0 (personal project)", url],
                               capture_output=True, text=True)
            d = json.loads(r.stdout)
            if d.get("object") == "error":
                raise RuntimeError(d.get("details"))
        except Exception as e:
            print(f"  fetch {code}: {e}", file=sys.stderr)
            return []
        cards.extend(d.get("data", []))
        url = d.get("next_page") if d.get("has_more") else None
        time.sleep(0.12)
    json.dump(cards, open(path, "w"))
    return cards


def classify(c):
    fe = c.get("frame_effects") or []
    pt = c.get("promo_types") or []
    return {
        "set": c.get("set"), "name": c.get("name"), "rarity": c.get("rarity"),
        "lang": c.get("lang"), "collector_number": c.get("collector_number", ""),
        "basic": "Basic" in (c.get("type_line") or ""),
        "borderless": c.get("border_color") == "borderless",
        "extendedart": "extendedart" in fe, "showcase": "showcase" in fe,
        "retro": c.get("frame") == "1997", "fullart": bool(c.get("full_art")),
        "textless": bool(c.get("textless")), "surge": "surgefoil" in pt,
        "finishes": c.get("finishes") or [], "prices": c.get("prices") or {},
    }


def rarities_in(text):
    t = text.lower()
    out = set()
    if "uncommon" in t:
        out.add("uncommon")
    t2 = t.replace("uncommon", " ")
    if "common" in t2:
        out.add("common")
    if "mythic" in t:
        out.add("mythic")
    t3 = t.replace("mythic rare", " ").replace("mythic", " ")
    if "rare" in t3:
        out.add("rare")
    return out


def parse_pct(outcome):
    if outcome.get("pct") is not None:
        return outcome["pct"]
    t = (outcome.get("pctText") or "")
    m = re.search(r"(\d+(?:\.\d+)?)\s*%", t)
    if m:
        return float(m.group(1))
    m = re.search(r"1 in (\d+)", t)
    if m:
        return 100.0 / int(m.group(1))
    return None


def slot_count(slot):
    c = slot.get("count", 1)
    if isinstance(c, (int, float)):
        return float(c)
    m = re.match(r"(\d+)\s*-\s*(\d+)", str(c))
    if m:
        return (int(m.group(1)) + int(m.group(2))) / 2
    return 1.0


TREATMENT_WORDS = ("borderless", "extended-art", "extended art", "showcase",
                   "retro frame", "full-art", "full art", "textless")


def _numkey(cn):
    m = re.match(r"(\d+)", str(cn))
    return int(m.group(1)) if m else 99999


def price_outcome(label, slot_name, sole, pool_stated, printings, commander_code,
                  main_code=None):
    """Return (avg_price, matched_distinct_cards) or (None, n).

    Scope and treatment filters come from the outcome LABEL (slot names list
    every possibility and would pollute them); the slot name is only a
    fallback for finish, and for everything when the slot has one outcome.
    Pools are distinct cards: printings are grouped by name and each card is
    represented by its most category-appropriate printing.
    """
    t = label.lower()
    s = slot_name.lower()
    wide = t if not sole else (t + " " + s)
    rar = rarities_in(t) or (rarities_in(s) if sole else set())
    if not rar and "basic" not in wide:
        return None, 0
    scope = None
    for kw, code in SCOPE_KEYWORDS:
        if kw in t:
            scope = code
            break
    if scope is None and "commander" in t and commander_code:
        scope = commander_code
    if scope is not None:
        cand = [p for p in printings if p["set"] == scope]
    elif main_code:
        # Default pool is the main set only; companion-set cards enter via
        # labeled outcomes (Commander, Special Guests, bonus sheets...).
        cand = [p for p in printings if p["set"] == main_code]
    else:
        cand = list(printings)
    if "basic" in wide and "land" in wide:
        cand = [p for p in cand if p["basic"]]
    elif rar:
        cand = [p for p in cand if p["rarity"] in rar]
    treat_text = t if any(w in t for w in TREATMENT_WORDS) else (wide if sole else t)
    if "borderless" in treat_text:
        cand = [p for p in cand if p["borderless"]]
    if "extended-art" in treat_text or "extended art" in treat_text:
        cand = [p for p in cand if p["extendedart"]]
    if "showcase" in treat_text:
        cand = [p for p in cand if p["showcase"]]
    if "retro frame" in treat_text:
        cand = [p for p in cand if p["retro"]]
    if "full-art" in treat_text or "full art" in treat_text:
        cand = [p for p in cand if p["fullart"]]
    if "textless" in treat_text:
        cand = [p for p in cand if p["textless"]]
    fin_text = t if "foil" in t else (t + " " + s)
    if "surge" in t:
        cand = [p for p in cand if p["surge"]]
        field = "usd_foil"
    elif "foil-etched" in fin_text or "etched" in fin_text:
        cand = [p for p in cand if "etched" in p["finishes"]]
        field = "usd_etched"
    elif "non-foil" in fin_text or "nonfoil" in fin_text:
        cand = [p for p in cand if "nonfoil" in p["finishes"] and not p["surge"]]
        field = "usd"
    elif "foil" in fin_text:
        cand = [p for p in cand if "foil" in p["finishes"] and not p["surge"]]
        field = "usd_foil"
    else:
        cand = [p for p in cand if not p["surge"]]
        field = None
    if not cand:
        return None, 0
    want_ja = "japan" in t
    groups = {}
    for p in cand:
        groups.setdefault(p["name"], []).append(p)
    if pool_stated:
        tol = max(2, round(pool_stated * 0.3))
        if abs(len(groups) - pool_stated) > tol:
            return None, len(groups)
    vals = []
    for name, ps in groups.items():
        def score(p):
            return (0 if (p["lang"] == "ja") == want_ja else 1,
                    1 if p["borderless"] else 0,
                    1 if p["extendedart"] else 0,
                    1 if p["showcase"] else 0,
                    1 if p["surge"] else 0,
                    1 if p["fullart"] else 0,
                    _numkey(p["collector_number"]))
        ps_sorted = sorted(ps, key=score)
        v = None
        for p in ps_sorted:
            raw = p["prices"].get(field) if field else (p["prices"].get("usd") or p["prices"].get("usd_foil"))
            if raw:
                try:
                    v = float(raw)
                    break
                except ValueError:
                    pass
        if v is not None:
            vals.append(v)
    if not vals:
        return None, len(groups)
    return sum(vals) / len(vals), len(groups)


SKIP_WORDS = ("art card", "token", "ad card", "god pack", "serialized",
              "breakdown not published", "the list")


def main():
    from datetime import date
    today = date.today().isoformat()
    summary = []
    for path in sorted(os.listdir(DATA)):
        if not path.endswith(".json"):
            continue
        spec = json.load(open(os.path.join(DATA, path)))
        code = spec["setCode"].lower()
        codes = [code] + COMPANIONS.get(code, [])
        printings = []
        for sc in codes:
            printings += [classify(c) for c in fetch_set(sc)]
        print(f"{spec['setCode']}: {len(printings)} printings from {codes}")
        packs_out = []
        for pack in spec.get("packs", []):
            ev, priced, total = 0.0, 0, 0
            outcomes_out = []
            for slot in pack.get("slots", []):
                cnt = slot_count(slot)
                sole = len(slot.get("outcomes", [])) == 1
                for o in slot.get("outcomes", []):
                    label = o.get("label", "")
                    low = label.lower()
                    if any(w in low for w in SKIP_WORDS):
                        continue
                    total += 1
                    pct = parse_pct(o)
                    if pct is None and sole:
                        pct = 100.0
                    if pct is None:
                        continue
                    avg, matched = price_outcome(label, slot.get("name", ""), sole,
                                                 o.get("pool"), printings,
                                                 COMMANDER_SET.get(code), code)
                    if avg is None:
                        continue
                    contrib = pct / 100.0 * cnt * avg
                    ev += contrib
                    priced += 1
                    outcomes_out.append({
                        "slot": slot.get("name"), "label": label,
                        "ev": round(contrib, 4), "avgPrice": round(avg, 2),
                        "poolMatched": matched})
            if total and ev > 0:
                packs_out.append({
                    "type": pack["type"], "evPerPack": round(ev, 2),
                    "evPerBox": round(ev * (pack.get("packsPerBox") or 0), 2) or None,
                    "coveragePct": round(100.0 * priced / total),
                    "pricedOutcomes": priced, "totalOutcomes": total,
                    "outcomes": outcomes_out})
                summary.append((spec["setCode"], pack["type"], round(ev, 2),
                                round(100.0 * priced / total)))
        if packs_out:
            json.dump({"setCode": spec["setCode"], "generatedAt": today,
                       "source": "Scryfall prices (TCGplayer market via Scryfall)",
                       "packs": packs_out},
                      open(os.path.join(OUT, code + ".json"), "w"), indent=1)
    print("\n=== EV SUMMARY ===")
    for row in summary:
        print(f"{row[0]:>5} {row[1]:<22} ${row[2]:>8}  coverage {row[3]}%")


if __name__ == "__main__":
    main()
