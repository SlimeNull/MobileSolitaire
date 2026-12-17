# Spider Solitaire

Landscape Spider Solitaire for Android (`com.slimenull.solitaire`), written in Kotlin with no third-party dependencies.

- Difficulty: Easy (1 suit), Medium (2 suits), Hard (4 suits)
- Hints with a highlighted source/destination and a ghost preview, unlimited undo, tap-to-move and drag-and-drop
- Animated deal, flips, completed-run flights with sparkles, bouncing-card win celebration
- Procedurally synthesized sound effects, haptics
- Timer pauses whenever the app is in the background, loses focus, or a menu is open
- Per-difficulty statistics, game auto-save/restore, themes and card backs, English and Chinese UI

## Build

```bash
./gradlew :app:assembleRelease
```

The signing keystore is committed in `keystore/` (alias `solitaire`, store and key password `solitaire`).

Debug builds accept `--ez nearWin true` on launch to jump to a one-move-from-winning position.
