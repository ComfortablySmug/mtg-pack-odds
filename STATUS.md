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

## v0.1.0 — BUILT & PUBLISHED Dec 13, 2026 ~11:15 PM
- Package com.mtgpackodds, versionCode 1 / versionName "0.1.0". Scanner code stripped;
  fresh sources: Model.kt (org.json parsing of the data schema), OddsMath.kt, App.kt
  (set list, set detail, outcome detail, Live Box Tracker), MainActivity.kt.
- Features shipped: set browser + search; slot-by-slot published odds; per-card odds;
  per-box expected count + P(at least one); outcome detail (packs for 50%/90% on a
  specific card); Live Box Tracker (persisted to filesDir/tracker.json; collated-model
  next-pack odds + independent-model comparison, assumption labeled in-app).
- Data bundled: FRA, TRK, FDN (complete). 42 sets still to extract.
- EV not in v0.1.0 — lands once per-set Scryfall pool mapping is built.
- Build fix: Kotlin compile OOMed at the default 512MiB heap; gradle.properties now sets
  org.gradle.jvmargs=-Xmx3g (Mac builds; noted in the file).
- APK: 54,395,244 bytes, md5 7bfa30d7a33b745db72b914e7515591a.
  GitHub (public): https://github.com/ComfortablySmug/mtg-pack-odds
  Release v0.1.0: https://github.com/ComfortablySmug/mtg-pack-odds/releases/tag/v0.1.0
  Drive: MTGPackOdds-0.1.0.apk in the MTG folder. Mac: ~/Documents/MTGPackOdds-0.1.0.apk.
- NOT installed or device-tested yet.

## v0.2.0 — BREAK WATCH, BUILT & PUBLISHED Dec 13, 2026 ~11:35 PM
- Shashank's ask (Dec 13, 11:14 PM): glasses + phone camera watching a break live,
  odds for hits as they land.
- Ported from MTG Master Scanner (package-renamed): glasses/DatSdk.kt (callback scheme
  now "mtgpackodds"), GlassesViewModel, GlassesCameraSource, GlassesTts, PhotoDecode,
  CardOcr.kt, ScryfallApi.kt (extended with frame_effects / border_color / lang /
  full_art for classification). Deps added: CameraX 1.3.4, ML Kit text-recognition,
  exifinterface, mwdat-core/camera 1.1.0 (+ mockdevice debug). Manifest: CAMERA,
  BLUETOOTH(_CONNECT), DAT meta-data placeholders, mtgpackodds callback scheme.
- BreakWatch.kt: set/pack chips + shared tracker state (TrackerStore.kt, extracted from
  App.kt; Tracker and Break Watch read/write the same tracker.json). Capture -> OCR ->
  Scryfall exact/fuzzy resolve (family set codes FRA->FRC, TRK->TRC/SDS, +SPG) ->
  classify() ranks tracker categories from treatment signals (shatteredglass->fracture,
  ja lang->Japan Showcase, spg->Special Guests, showcase, borderless + mana-foil
  ambiguity, extendedart; rarity fallback; finish siblings always offered since a photo
  can't prove foil) -> one-tap confirm -> hit logged -> speakDue() speaks top-3 due
  categories' next-pack % via TTS. Phone: CameraX preview + manual capture + auto-watch
  (~6s). Glasses: register/start/capture via DAT (snapshot limit ~10/min, noted in UI).
  Manual name lookup fallback included.
- One compile fix during build: fully-qualified AutoMirrored ArrowBack -> import.
- APK: 91,098,108 bytes, md5 1a0da49c177c8b71b51fd6e12d7e9a12. GitHub release v0.2.0,
  Drive (MTG folder), Mac ~/Documents/MTGPackOdds-0.2.0.apk. Installs over v0.1.0.
- NOT device-tested: glasses registration for THIS app (new callback scheme) happens in
  the Meta AI app on first Connect; OCR accuracy on stream frames is the open question.

## v0.2.1 — data batch 2 (BUILT Dec 13, 2026 ~11:40 PM; distribution on hold)
- Extracted: The Hobbit (HOB), Teenage Mutant Ninja Turtles (TMT), Marvel Super Heroes
  (MSH) — 6 sets total now. TMNT note: the article's Play uncommon slot says "51 commons"
  (apparent typo); Collector section + Scryfall agree on 55 uncommons, used 55.
- APK built on the Mac (91,104,490 bytes, md5 92ec18fc6d3ec43b14002d1c71e3d1db, all 6 set
  files verified inside) and copied to Mac ~/Documents/MTGPackOdds-0.2.1.apk.
- HOLD: the sandbox-side APK retrieval tripped an execution-risk check on the transfer
  result, so the GitHub release + Drive upload of v0.2.1 are paused pending Shashank's
  go-ahead. The Mac Documents copy came straight from the Mac build output.

## v0.2.2 — data batch 3 (BUILT Dec 13, 2026 ~11:45 PM; distribution still on hold)
- Extracted: Marvel's Spider-Man (SPM), Avatar: The Last Airbender (TLA), FINAL FANTASY
  (FIN) — 9 sets total. SPM/TLA release dates verified from their articles.
- Built on the Mac, 9 set files verified inside the APK (md5 6bc21ac826de02a58ec61893582eb600),
  copied to Mac ~/Documents/MTGPackOdds-0.2.2.apk. GitHub/Drive distribution remains
  paused pending Shashank's go-ahead (see v0.2.1 note).

## v0.2.3 — data batch 4 (BUILT Dec 13, 2026 ~11:55 PM; distribution still on hold)
- Extracted: Lorwyn Eclipsed (ECL), Secrets of Strixhaven (SOS), Edge of Eternities
  (EOE) — 12 sets total. SOS set code + release date verified against Scryfall.
- Built on the Mac, 12 set files verified inside the APK (md5 71c7092ef7d5ef1166a7e9ff4cded618),
  copied to Mac ~/Documents/MTGPackOdds-0.2.3.apk.

## v0.2.4 — data batch 5 (BUILT Dec 13, 2026 ~12:05 AM; distribution still on hold)
- Extracted: Tarkir: Dragonstorm (TDM), Aetherdrift (DFT), Bloomburrow (BLB) — 15 sets.
  BLB caveat: its article publishes no MSRPs and no Play Booster slot percentages;
  Play slots are structural there, Collector fully detailed (noted in the set's notes).
- Built on the Mac, 15 set files verified inside the APK (md5 03beabb78bb5e9ecea4e7fd5d2c642ef),
  copied to Mac ~/Documents/MTGPackOdds-0.2.4.apk.

## v0.2.5 — data batch 6 (BUILT Dec 13, 2026 ~12:15 AM; distribution still on hold)
- Extracted: Duskmourn (DSK), Murders at Karlov Manor (MKM), Modern Horizons 3 (MH3)
  — 18 sets. MH3/MKM articles are prose-heavy: combined-category percentages are kept
  combined with pool labels rather than split; MH3's two-card slot percentages were
  published combined and are halved per card with a note.
- Built on the Mac, 18 set files verified inside the APK (md5 18e6838202f4b2be3a5cf656ffffb1ed),
  copied to Mac ~/Documents/MTGPackOdds-0.2.5.apk.

## v0.2.6 — data batch 7 (BUILT Dec 13, 2026 ~12:25 AM; distribution still on hold)
- Extracted: Outlaws of Thunder Junction (OTJ), Innistrad Remastered (INR), Ravnica
  Remastered (RVR) — 21 sets. RVR uses Draft Boosters (36/box) with the mana slot;
  INR/OTJ publish several odds only as combined cross-slot chances, kept as notes.
- Built on the Mac, 21 set files verified inside the APK (md5 250d610d3eccbaedf15eb95f78f742f4),
  copied to Mac ~/Documents/MTGPackOdds-0.2.6.apk.

## v0.2.7 — data batch 8 (BUILT Dec 13, 2026 ~12:30 AM; distribution still on hold)
- Extracted: The Lost Caverns of Ixalan (LCI, all three pack types), Wilds of Eldraine
  (WOE, Collector only — Draft/Set breakdowns were graphics), The Lord of the Rings
  (LTR, Collector only, incl. the Sol Ring / One Ring slot) — 24 sets.
- Built on the Mac, 24 set files verified inside the APK (md5 7c48bf1be32dc4b4eff84f9c4a05b5c0),
  copied to Mac ~/Documents/MTGPackOdds-0.2.7.apk.

## v0.2.8 — data batch 9 (BUILT Dec 13, 2026 ~12:35 AM; distribution still on hold)
- Extracted: Assassin's Creed (ACR, Beyond + Collector), March of the Machine (MOM,
  structural + finish rates), Phyrexia: All Will Be One (ONE, full Collector tables)
  — 27 sets.
- Built on the Mac, 27 set files verified inside the APK (md5 9218701524d6026cac23942398ba0a75),
  copied to Mac ~/Documents/MTGPackOdds-0.2.8.apk.

## v0.2.9 — data batch 10 (BUILT Dec 13, 2026 ~12:40 AM; distribution still on hold)
- Extracted: Commander Masters (CMM), Commander Legends: Battle for Baldur's Gate
  (CLB), Dominaria Remastered (DMR) — 30 sets. These three articles are mostly
  structural; published rates are captured, the rest is honestly marked unpublished.
- Built on the Mac, 30 set files verified inside the APK (md5 8233e6d93e931aaf1fb19f533d035708),
  copied to Mac ~/Documents/MTGPackOdds-0.2.9.apk.

## v0.2.10 — data batch 11 (BUILT Dec 13, 2026 ~12:45 AM; distribution still on hold)
- Extracted: Dominaria United (DMU), Double Masters 2022 (2X2), Kamigawa: Neon
  Dynasty (NEO) — 33 sets. DMU and NEO defer full breakouts to companion product
  articles; modeled only what the Collecting articles themselves publish.
- Built on the Mac, 33 set files verified inside the APK (md5 2ef1b53f5ddd40df5aba1d339da86045),
  copied to Mac ~/Documents/MTGPackOdds-0.2.10.apk.

## v0.2.11 — data batch 12 (BUILT Dec 13, 2026 ~12:50 AM; distribution still on hold)
- Extracted: Streets of New Capenna (SNC), Adventures in the Forgotten Realms (AFR),
  Commander Legends (CMR, full Collector slot list) — 36 sets.
- Built on the Mac, 36 set files verified inside the APK (md5 38752b94c24fcdf6158ec7d54c367515),
  copied to Mac ~/Documents/MTGPackOdds-0.2.11.apk.

## v0.2.12 — data batch 13 (BUILT Dec 13, 2026 ~12:55 AM; distribution still on hold)
- Extracted: Innistrad: Crimson Vow (VOW), Kaldheim (KHM, full Collector breakout),
  Modern Horizons 2 (MH2, full Set/Draft slot lists) — 39 sets.
- Built on the Mac, 39 set files verified inside the APK (md5 9cdd8117151b0ef7f85025ca6f95821e),
  copied to Mac ~/Documents/MTGPackOdds-0.2.12.apk.

## v0.2.13 — data batch 14 (BUILT Dec 13, 2026 ~1:00 AM; distribution still on hold)
- Extracted: Strixhaven: School of Mages (STX, full Collector slot list incl. the
  Mystical Archive slots), Zendikar Rising (ZNR, full Collector slot list) — 41 sets.
- Built on the Mac, 41 set files verified inside the APK (md5 b21b57796434046a1d4d95f6bfca6c17),
  copied to Mac ~/Documents/MTGPackOdds-0.2.13.apk.

## v0.3.0 — ALL 45 SETS EXTRACTED (BUILT Dec 13, 2026 ~1:05 AM; distribution still on hold)
- Final batch: Doctor Who (WHO), Fallout (PIP), March of the Machine: The Aftermath
  (MAT, full Epilogue structure with 1-in-N rates), Nauctis: The Sunken Realm (NAU,
  full Booster Pack + Collector structure from the first-look article, God Pack rates).
- All 45 Collecting-article sets are now in the app. Data extraction is COMPLETE.
- Built on the Mac, 45 set files verified inside the APK (md5 5f60f0d49f0d3b9ab6f7871879e94c16),
  copied to Mac ~/Documents/MTGPackOdds-0.3.0.apk.
- Remaining roadmap: EV (needs per-set Scryfall pool mapping); APK distribution for
  v0.2.1+ still awaits Shashank's explicit go-ahead (flagged-transfer hold).

## v0.3.0 DISTRIBUTED (Dec 13, 2026 ~11:40 PM, on Shashank's explicit go-ahead)
- APK pulled from the Mac in 2 MB chunks; reassembled md5 matches the build output
  exactly (5f60f0d49f0d3b9ab6f7871879e94c16, 91,170,712 bytes).
- GitHub release v0.3.0: https://github.com/ComfortablySmug/mtg-pack-odds/releases/tag/v0.3.0
- Drive (MTG folder): file 1xNQeq6e4A-gJdNJLk_xK88m5QOYjvx-I. Distribution hold LIFTED.

## v0.4.0 — EV (BUILT Dec 14, 2026 ~12:05 AM)
- New: expected value per pack and per box, shown on each set's pack view.
  Pipeline: ev/build_ev.py fetches Scryfall printings per set family, classifies
  pools (rarity / finish / treatment / bonus-sheet scope), matches published
  outcomes to distinct-card pools (pool-size checked against the article's
  stated pool), and prices them with Scryfall (TCGplayer market) prices.
  Output in data-ev/, bundled as assets/ev/ (43 of 45 sets have priceable
  categories; Doctor Who and Fallout published no priceable odds structure).
- Honesty rules: an outcome is priced only with a known probability and a
  verified pool match; every pack's EV carries a coverage % and the app labels
  partial EV as partial, with the price date. Prices as of Dec 13, 2026.
- Built on the Mac (md5 0d0032aab7099dfc038703b28874b23a), 43 EV files + 45 set
  files verified inside the APK; copied to Mac ~/Documents/MTGPackOdds-0.4.0.apk.
- Distributed Dec 14, 2026: GitHub release v0.4.0 + Drive file
  1OofEmzN_IFDuI4sMGnnr48qfIdgcHGwh (APK chunk-retrieved from the Mac, md5 verified).
