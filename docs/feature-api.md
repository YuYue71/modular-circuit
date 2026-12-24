# Source API

Implement one interface in `tw.yuyue.modularcircuit.api` and register a single instance before configuration loads. Rebuild the project to include your contribution.

| Interface | Callbacks |
| --- | --- |
| ToggleFeature | onEnable, tick, onDisable. Override defaultEnabled for the initial preference. |
| HoldFeature | Same callbacks while held. Menus and focus loss release the binding. |
| ActionFeature | execute once when permitted. |
| SettingsScreenProvider | Optional custom gear screen for structured settings. Return to the supplied parent on close. |
| ScreenProvider | createScreen(parent) for a one-shot tool. |
| HudRenderer, WorldRenderer | Add either to a continuous feature to draw only while active. |

Use unique stable lower-case ASCII IDs with digits and underscores. Use category() to select visual (all rendering and overlays), features (gameplay aids), tools (standalone screens), fixes (vanilla behavior changes) or other. Unknown categories appear in Other. For Other, subcategory() selects combat, player, movement, inventory, building, display or system (default). All includes every feature. defaultKey() uses MaLiLib keyboard names, e.g. Y,C. Leave it empty for no binding. requiresWorld() defaults to false. Override it when keeping world-specific data.

Return the same Setting instances from settings(). Factories include bool, integer, decimal, color, string and choice. Colors use #RRGGBB or #RRGGBBAA. Read get() during callbacks. The menu persists edits automatically. Avoid registering independent listeners that bypass suspension. Run callbacks on the client thread, keep them short and make cleanup safe after partial initialization. Runtime errors in continuous callbacks disable that feature.

## Shortcut modes

Override `triggerModes()` to return a stable, nonempty subset of the modes supported by your feature. The first item is the default for new bindings, upgrades and resets. For example, a visual feature can return `List.of("hold", "toggle", "inverse")`. Use `toggle`, `hold`, `inverse` or `double` for ToggleFeature. HoldFeature uses `hold`. ActionFeature accepts `press`, `release` or `double`. ScreenProvider also supports `hold` and `toggle`. Return a single screen and let the client manage its lifetime. Holding or suspending a toggle leaves the saved preference intact.

## Signal analysis

Call `analysis.SignalAnalysis.comparator(world, pos)` on the client thread for a loaded comparator. The returned reading exposes rear, left and right inputs relative to the output direction, output, estimated and subtract. A level of -1 means unavailable. Preserve the estimate flag when displaying results. The client initializer handles per-tick cache invalidation and asynchronous integrated server requests. Avoid retaining readings across ticks.

Use `calculate(rear, left, right, subtract)` for standalone calculations. For `weak`, `strong` and `emitted`, pass the source position and direction from receiver to source. `analog` returns -2 when a block has no comparator-readable output.
