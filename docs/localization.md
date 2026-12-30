# Language resources

Edit UTF-8 JSON under `src/main/resources/assets/origo/lang/`. Add en_us.json entries first, then zh_tw.json and zh_cn.json. Keep identifiers, format placeholders and their order consistent.

Use `mc.category.<category>`, `mc.feature.<id>.name`, `mc.feature.<id>.description`, `mc.feature.<id>.usage` (instructions shown by Help in the expanded feature row), `mc.feature.<id>.<setting>`, `mc.feature.<id>.<setting>.<choice>` and the optional `mc.feature.<id>.<setting>.hint` (an extra tooltip line for a setting its label alone cannot explain). Keep Text.translatable values until rendering. Label timing settings with their unit, for example `(ms)`, and write Traditional Chinese text with half-width punctuation. Select each language in Minecraft and reopen the menu to check search terms and tooltips.
