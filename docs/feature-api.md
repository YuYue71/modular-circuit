# Source API

Implement one interface in `tw.yuyue.modularcircuit.api` and register a single instance before configuration loads. Rebuild the project to include your contribution.

| Interface | Callbacks |
| --- | --- |
| ToggleFeature | onEnable, tick, onDisable. Override defaultEnabled for the initial preference. |
| HoldFeature | Same callbacks while held. Menus and focus loss release the binding. |
| ActionFeature | execute once when permitted. |
| SettingsScreenProvider | Optional custom screen for structured settings, opened from the feature's expanded row. Return to the supplied parent on close. |
| ScreenProvider | createScreen(parent) for a one-shot tool. |
| HudRenderer, WorldRenderer | Add either to a continuous feature to draw only while active. |

Use unique stable lower-case ASCII IDs with digits and underscores. The settings screen has six tabs: Redstone, Display, Features, Movement, Combat and General. Built-in features are placed by gui/Catalog. A feature not listed there is placed by its category(): visual goes to Display and tools to Redstone. For features, fixes and any other category, subcategory() decides first: combat, movement and display go to their tabs, building, inventory and player go to Features. Without a matching subcategory, features and fixes go to Features and everything else goes to General. Search covers every tab. defaultKey() uses MaLiLib keyboard names, e.g. Y,C. Leave it empty for no binding. requiresWorld() defaults to false. Override it when keeping world-specific data.

Return the same Setting instances from settings(). Factories include bool, integer, millis, decimal, color, string and choice. Colors use #RRGGBB or #RRGGBBAA. Read get() during callbacks. The menu persists edits automatically. Avoid registering independent listeners that bypass suspension. Run callbacks on the client thread, keep them short and make cleanup safe after partial initialization. Runtime errors in continuous callbacks disable that feature.

## Timing settings

The mod runs on the client alone, so every feature works without server support or permission. Use `Setting.millis(id, initialMs, minMs, maxMs)` for delays, intervals and cooldowns. The value is a whole number of milliseconds, shown with a unit, and typed text may carry one: `250`, `250ms`, `2gt` (game ticks), `1rt` (redstone ticks) or `0.5s`. Client ticks are 50 ms apart, so an interval below 50 ms means several actions in one tick; `play.Pace` schedules them. Values that are inherently game ticks or physics, such as redstone timing or speeds in blocks per tick, stay as they are.

To move an older setting to milliseconds, give it a new id (for example `delay` becomes `delay_ms`) and chain a converter that reads the old id once when the new one is missing: `ticks("delay")` reads game ticks and multiplies by 50, `seconds("delay")` multiplies seconds by 1000, and `perTick("rate")` turns actions per tick into an interval (n per tick becomes 50 / n ms). Results are clamped into the new range, and text that is not a number is rejected like any invalid saved value. `was("old_id")` is for plain renames in the same unit. Whole features can be merged or renamed in `FeatureManager`, which moves their saved entries when the config loads.

## Shortcut modes

Override `triggerModes()` to return a stable, nonempty subset of the modes supported by your feature. The first item is the default for new bindings, upgrades and resets. For example, a visual feature can return `List.of("hold", "toggle", "inverse")`. Use `toggle`, `hold`, `inverse` or `double` for ToggleFeature. HoldFeature uses `hold`. ActionFeature accepts `press`, `release` or `double`. ScreenProvider also supports `hold` and `toggle`. Return a single screen and let the client manage its lifetime. Holding or suspending a toggle leaves the saved preference intact.

## Signal analysis

Call `analysis.SignalAnalysis.comparator(world, pos)` on the client thread for a loaded comparator. The returned reading exposes rear, left and right inputs relative to the output direction, output, estimated and subtract. A level of -1 means unavailable. Preserve the estimate flag when displaying results. The client initializer handles per-tick cache invalidation and asynchronous integrated server requests. Avoid retaining readings across ticks.

Use `calculate(rear, left, right, subtract)` for standalone calculations. For `weak`, `strong` and `emitted`, pass the source position and direction from receiver to source. `analog` returns -2 when a block has no comparator-readable output.
