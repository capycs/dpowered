# IV Tracker (Pokémon GO, Android)

Reads a Pokémon's detail screen with on-device OCR, works out its IVs, and keeps a
history you can export as CSV. Phase 1 of a bigger tool: IVs and tracking first.

**It is not a modified game client.** That was the original idea; here's why it isn't, and what it is instead.

## Research: why not a modded client

| Approach | What it means | Risk |
|---|---|---|
| Modified/repackaged game APK | Patch the game, re-sign, sideload | Highest. The re-signed APK fails the game's integrity/signature checks; Niantic has a long record of bans for tampered clients and unofficial-API tools. It also breaks every game update. |
| Tool that logs in as you (unofficial API) | Reads your account's Pokémon straight from Niantic's servers | High. Login-based IV checkers and trackers are what the documented ban waves hit. |
| **Screen reader (this app)** | Captures the screen, OCRs the numbers, does the math locally | Lowest. Same approach as Calcy IV / Poke Genie. Never touches the game process, files, network traffic or your login. Not officially endorsed by Niantic, but no ban wave has targeted it. |

The IV math doesn't need anything hidden: CP and HP are public formulas over base
stats (from the public game master) and a level multiplier. Everything the app needs is on screen.

Sources: [Pokémon GO Hub – third-party app security update](https://pokemongohub.net/post/news/new-niantic-security-measure-deployed-third-party-apps-affected/),
[Mein-MMO – banned for IV calculators](https://mein-mmo.de/en/pokemon-go-gebannt-fuer-iv-rechner,157947),
[iMore – shadow bans](https://imore.com/pokemon-go-shadow-bans),
[Android – Media projection](https://developer.android.com/media/grow/media-projection),
[Android – foreground service types](https://developer.android.com/guide/components/fg-service-types).

## How it works on Android

1. **Draw over apps** (`SYSTEM_ALERT_WINDOW`): a floating **IV** bubble sits over the game.
2. **Screen capture** (`MediaProjection`): Android asks for consent every session. On
   Android 14+ the consent is single-use and the app must run a foreground service of type
   `mediaProjection`; the app forces "entire screen" (not single-app) so the bubble keeps working.
   You'll see the system's screen-sharing indicator while it runs. That's expected.
3. **Tap the bubble** on a Pokémon's detail screen. The newest frame goes through
   **ML Kit text recognition** (model bundled in the APK, runs offline).
4. The parser pulls out **CP**, **max HP**, **power-up stardust** and the **species**
   (from the name line, or from the "XYZ CANDY" line if it's nicknamed).
5. The calculator tries every level (1–51 in half steps) × every IV combo (16³) and keeps
   those that reproduce the CP and HP exactly:

   ```
   CP = max(10, floor((BaseAtk+IVatk) * sqrt(BaseDef+IVdef) * sqrt(BaseSta+IVsta) * CPM² / 10))
   HP = max(10, floor((BaseSta+IVsta) * CPM))
   ```

   Stardust pins the level to a ~2-level band. Lucky (IV floor 12, half dust), shadow
   (×1.2 dust), purified (+2 IVs, min level 25), Best Buddy (+1 level), trade/raid/hatch
   floors and the in-game appraisal (stars + bars) narrow it further.
6. A panel shows the matching combos; **Save** adds it to the history. Fix anything OCR got wrong in the panel.

## Project layout

```
core/   Pure Kotlin. IV math, game data, OCR text parser, history store. Unit-tested on any JVM.
app/    Android app: MainActivity, ScanService (capture + bubble + panel), ScreenGrabber, TextReader (ML Kit), IvPanel.
tools/gen_data.py   Regenerates core/src/main/resources/*.csv from the game master.
```

## Build and install

You need Android Studio (or the Android SDK + JDK 17+).

- **Android Studio:** File → Open → this `pogo-iv-tracker` folder → Run on your phone.
- **Command line:**
  ```
  ./gradlew :app:assembleDebug
  adb install app/build/outputs/apk/debug/app-debug.apk
  ```
- Core tests (no Android SDK needed): `./gradlew :core:test`

Without `local.properties`/`ANDROID_HOME` the build only includes `:core`; Android Studio writes `local.properties` for you.

Requires Android 10+ (minSdk 29). Targets Android 16 (API 36).

## Using it

1. Open IV Tracker → enter your trainer level (optional) → **Allow drawing over apps**.
2. **Start scanner** → accept the screen-capture prompt.
3. In Pokémon GO, open a Pokémon → tap the **IV** bubble.
4. Check the species/CP/HP/dust, tick lucky/shadow/etc., optionally set the appraisal → **Save**.
5. Back in the app: saved list (long-press to delete) and **Export CSV**.

You can also use the manual check in the app without the scanner.

## Status: what's verified and what isn't

- ✅ `core` IV math: unit-tested, including a 300-case round trip over random species/levels/IVs
  and published values (15/15/15 Mewtwo = 4178 CP at L40, 4724 at L50).
- ✅ Parser: tested on synthetic OCR text, including common OCR errors (O↔0, l↔1, typos in names).
- ⚠️ `app`: type-checked against the Android 16 framework, but **not yet built into an APK or run
  on a phone**. ML Kit couldn't be downloaded in the environment this was written in. Expect a
  first round of on-device fixes, especially in OCR line parsing on real screenshots.

## Next steps (roadmap)

- Read the appraisal bars automatically (bar length gives the exact IV).
- Read the level arc to pin the level without stardust.
- PvP rank (Great/Ultra League), evolution previews, search-string export.
- Non-English clients.
- Mega/Dynamax forms (they use different stats; not handled yet).

## Updating game data

New Pokémon or a balance change:

```
curl -o /tmp/gm.json https://raw.githubusercontent.com/PokeMiners/game_masters/master/latest/latest.json
python3 tools/gen_data.py /tmp/gm.json
./gradlew :core:test
```
