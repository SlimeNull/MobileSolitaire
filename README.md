# Solitaire Suite

Landscape solitaire collection for Android (`com.slimenull.solitaire`), written in Kotlin with no third-party dependencies.

![Home screen](docs/screenshots/home.jpg)

## Screenshots

<table>
  <tr>
    <td><img src="docs/screenshots/klondike.jpg" alt="Klondike"><br><b>Klondike</b> — Draw 1 / Draw 3</td>
    <td><img src="docs/screenshots/spider.jpg" alt="Spider"><br><b>Spider</b> — 1 / 2 / 4 suits</td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/freecell.jpg" alt="FreeCell"><br><b>FreeCell</b> — numbered deals</td>
    <td><img src="docs/screenshots/pyramid.jpg" alt="Pyramid"><br><b>Pyramid</b> — pairs that add up to 13</td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/tripeaks.jpg" alt="TriPeaks"><br><b>TriPeaks</b> — one-tap chains</td>
    <td><img src="docs/screenshots/spider-hint.jpg" alt="Hint"><br><b>Hint</b> — next move of a solver-verified winning line, with a ghost preview</td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/win-celebration.jpg" alt="Win celebration"><br><b>Win</b> — bouncing-card celebration</td>
    <td><img src="docs/screenshots/win.jpg" alt="Results"><br><b>Results</b> — time, score, moves and new records</td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/menu.jpg" alt="Pause menu"><br><b>Pause menu</b> — modes, restart, rules, statistics</td>
    <td><img src="docs/screenshots/settings.jpg" alt="Settings"><br><b>Settings</b> — sound, vibration, winnable deals, felt and card backs</td>
  </tr>
</table>

## Games

- **Klondike** — Draw 1 / Draw 3, unlimited passes, standard scoring with time bonus, Auto Complete
- **Spider** — 1 / 2 / 4 suits, stock in the bottom-right, completed runs in the bottom-left
- **FreeCell** — numbered deals (classic deal generator), supermoves, automatic safe foundation moves, Auto Complete
- **Pyramid** — pairs to 13, kings with one tap, three passes through the stock
- **TriPeaks** — one-tap play with K/A wrap, chain scoring, peak bonuses

Shared features: tap to select (the movable run is highlighted) then tap the destination, double tap to auto-move,
drag and drop, unlimited undo, hints with ghost previews, "no more moves" detection, animated deals, flips and
celebrations, synthesized sound effects, haptics, per-game saved games, per-game/per-mode statistics, themes and
card backs, English and Chinese UI. The timer pauses whenever the app is in the background, loses focus, or a menu is open.

## Winnable deals and hints

With "Winnable deals only" (on by default) new games draw from vetted seed lists in `app/src/main/assets/deals/`,
generated offline by `DealGeneratorTest`:

- Klondike, FreeCell, Pyramid, TriPeaks and 1-suit Spider keep only deals that a simulated player — one who sees
  just the face-up cards and follows the game's hints — wins in at least 30–40% of attempts.
- 2- and 4-suit Spider keep deals a full-information solver wins within a small search budget (clear lines).

Every kept deal is proven winnable by replaying a winning line through the real engine. The Hint button runs the
solver from the current position in the background and suggests the next move of a winning line, or warns that
the position can no longer be won. Regenerate the lists with:

```bash
./gradlew :app:testDebugUnitTest --tests '*DealGenerator*' -PgenDeals=all
```

## Build

```bash
./gradlew :app:assembleRelease
```

The signing keystore is committed in `keystore/` (alias `solitaire`, store and key password `solitaire`).

Debug builds accept `--ez nearWin true` (Spider one move from winning), `--ez spiderRun true` (Spider one move
from completing a run, with stock left) or `--ez klondikeAuto true` (Klondike ready for Auto Complete) on launch.
