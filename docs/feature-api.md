# Source API for 0.1

Implement one interface in `tw.yuyue.modularcircuit.api` and register a single instance before configuration loads. Rebuild the project to include your contribution.

| Interface | Callbacks |
| --- | --- |
| ToggleFeature | onEnable, tick, onDisable. Override defaultEnabled for the initial preference. |
| HoldFeature | Same callbacks while held. Menus and focus loss release the binding. |
| ActionFeature | execute once when permitted. |
| ScreenProvider | createScreen(parent) for a one-shot tool. |
| HudRenderer, WorldRenderer | Add either to a continuous feature to draw only while active. |

Use unique stable lower-case ASCII IDs with digits and underscores. category() selects a dynamic group. defaultKey() uses MaLiLib keyboard names, e.g. Y,C. Leave it empty for no binding. requiresWorld() defaults to false. Override it when keeping world-specific data.

Return the same Setting instances from settings(). Factories include bool, integer, decimal, color, string and choice. Colors use #RRGGBB or #RRGGBBAA. Read get() during callbacks. The menu persists edits automatically. Avoid registering independent listeners that bypass suspension. Run callbacks on the client thread, keep them short and make cleanup safe after partial initialization. Runtime errors in continuous callbacks disable that feature.
