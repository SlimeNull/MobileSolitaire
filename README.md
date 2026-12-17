# Solitaire Suite

Landscape solitaire collection for Android (`com.slimenull.solitaire`), written in Kotlin with no third-party dependencies.

Games:

- **Klondike** — Draw 1 / Draw 3, unlimited passes, standard scoring with time bonus, Auto Complete
- **Spider** — 1 / 2 / 4 suits, stock in the bottom-right, completed runs in the bottom-left
- **FreeCell** — numbered deals (classic deal generator), supermoves, automatic safe foundation moves, Auto Complete
- **Pyramid** — pairs to 13, kings with one tap, three passes through the stock
- **TriPeaks** — one-tap play with K/A wrap, chain scoring, peak bonuses

Shared features: tap to select (the movable run is highlighted) then tap the destination, double tap to auto-move,
drag and drop, unlimited undo, hints with ghost previews, "no more moves" detection, animated deals, flips and
celebrations, synthesized sound effects, haptics, per-game saved games, per-game/per-mode statistics, themes and
card backs, English and Chinese UI. The timer pauses whenever the app is in the background, loses focus, or a menu is open.

## Winnable deals

With "Winnable deals only" (on by default) new games draw from solver-verified seed lists in
`app/src/main/assets/deals/`. Each seed was solved by a full-information solver (`game/Solvers.kt`:
depth-first search for Spider 1/2 suits, Klondike, Pyramid and TriPeaks, beam search for 4-suit Spider) and the
solution was replayed through the real engine to confirm a win. FreeCell skips the eight unsolvable deals
among #1–#1,000,000. Regenerate the lists with:

```bash
./gradlew :app:testDebugUnitTest --tests '*DealGenerator*' -PgenDeals=all
```

## Build

```bash
./gradlew :app:assembleRelease
```

The signing keystore is committed in `keystore/` (alias `solitaire`, store and key password `solitaire`).

Debug builds accept `--ez nearWin true` (Spider one move from winning) or `--ez klondikeAuto true`
(Klondike ready for Auto Complete) on launch.
