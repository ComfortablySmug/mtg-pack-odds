# MTG Pack Odds — project status

Requested by Shashank Dec 13, 2026. Android app (Kotlin/Compose, same stack/build pipeline as MTG Master Scanner).

## Scope (his words)
- Odds for EVERY set that has a WotC "Collecting <Set>" article that gives the odds.
- Data source: WotC's official Collecting articles ONLY for odds (percentages as published).
  Per-card odds derived: category % / number of cards in that category (WotC publishes
  category odds; cards within a category are equally likely). "<1%" stays "<1%".
- Scryfall supplies card pool lists + market prices (EV), never odds.

## Enumeration (Dec 13, 2026)
- WotC news archive search "collecting", pages 1-8 -> 45 unique collecting-* feature URLs
  in article-urls.txt. Pages 7-8 added none. Some early articles may not publish odds
  tables; verify per article during extraction and mark odds-bearing or not.

## Design notes
- Per set: pack types (Play/Set/Draft/Collector as the article gives), each with slots;
  each slot has outcomes with published % and pool size where stated.
- Per category show THREE numbers: per-pack %, expected count per box, and chance of
  at least one per box. (Shashank's Foundations note, Dec 13: mana foil = 8.4% rare +
  1.6% mythic = 10%/pack -> ~1.2 expected per 12-pack box; Japan Showcase = 9% + 1%
  fracture = 10%/pack -> same. "Pretty much one of each per box" = the expected-count view.)
- EV: per-pack and per-box expected value from Scryfall prices for the pools that map
  cleanly to Scryfall printings; partial EV labeled as such.
- LIVE BOX TRACKER (added Dec 13, 2026, Shashank's Whatnot scenario): pick a set + box,
  tap off packs as they open and log hits per category; the app updates CONDITIONAL odds
  for the remaining packs. Rationale: a box is a finite, collated pool, not independent
  draws — categories that average ~1/box cluster tightly, so dry packs genuinely raise
  the odds on what's left. Show base odds AND the conditional estimate side by side,
  with the assumption labeled ("assumes this box holds the expected number of hits").
  Worked example (FDN Collector): mana foil 10%/pack base; after 8 dry packs of 12,
  collated model (1 in the box) -> next pack 1-in-4 (25%), and it is certainly in the
  last 4; pure-independence model would say still 10%/pack, 34% for >=1 in the last 4.
  Truth sits between, closer to collated for WotC boxes. Note FDN mana foil and Japan
  Showcase share one slot (mutually exclusive within that slot): 10% + 10% of the same
  slot, alongside borderless 41.3%, extended-art 33.2%, Special Guests 5.5%.
- Data = one JSON per set under data/, bundled as app assets; adding a set = adding a file.

## Pipeline
- articles/ holds fetched HTML + stripped text per article (curl works from the sandbox).
- Extraction: read each article's Product Details booster sections, transcribe to JSON.
