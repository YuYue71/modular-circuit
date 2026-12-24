# 1.5.1

- Add movement fixes: creative-style flight, elytra cruise control, riptide boost, riptide without water and knockback control. They run client-side on any server. Client-side flight needs `allow-flight=true` on that server.
- Add the optional server component `modular-circuit-<version>-server.jar`. Rules in `config/modular_circuit/server.json` allow each feature for `all`, `op` (default) or `off`, and refused features turn off. Singleplayer hosts are always allowed.
- Add auto elytra, choose the items that mine through entities, set sound volumes by group with a recent sound ID list, show your own speed in motion vectors, and allow gamma up to 100000%.
- Light levels use small squares with the level inside. Fluid arrows are thicker and sit on the surface. Tunnel scans reach 128 blocks across and 256-block tunnels. Fullbright is now Gamma override.
- Add frame shapes (full, dashed, corners, translucent fill, inset) and colors (original, custom, flashing RGB cycle) with an optional glow to every overlay that draws frames, an overlay legend and a Solo view key that cycles through the drawing overlays.
- Fluid arrows lie flat on the surface in the signal path arrow style. Your own speed in motion vectors moves beside the right end of the hotbar with adjustable position, size and opacity.
- New defaults for the new features follow the author's tested settings, for example light numbers and safe spots, fluid levels, 48-block tunnel scans, enderman look-away and a faster elytra cruise. All toggles still start off.
- Fix light and fluid numbers hidden by the overlay range filter, and enderman look-away doing nothing while the mouse moved.
- Share movement, rotation, offhand and click inputs between features so only one feature controls each at a time.

# 1.5.0

- Add projectile trajectories with real flight traces, falling block landings, explosion previews with certain and possible blocks, and motion vectors.

# 1.4.2

- Add tooltip stack ratio and container comparator signal, container item highlights, offhand swap, elytra / chestplate swap and auto totem.

# 1.4.1

- Add fullbright, hidden screen effects, boss bar stacking and name hiding.

# 1.4.0

- Add mob spawn light levels, sculk sensor ranges with vibration paths, fluid flow and tunnel and hole scans.

# 1.3.2

- Add interaction guard with a hold bypass, mine through entities, place on liquids, rotation lock with a hold unlock, enderman stare guard and sound filter.

# 1.3.1

- Add seven groups under Other for features registered there and keep all rendering controls in Visuals.
- Add combined block filters, storage counts, entity outlines, tracers, owner IDs and per-dimension markers. Entity IDs is now Entity info.
- Block highlights show through blocks by default, reach up to 255 blocks with section scans and keep up to 8192 nearest boxes.
- Add an all-ores preset, unlimited loaded-chunk filtering and an exposed-only option to selective rendering.
- Rename features to describe what they do, for example Block render filter, Signal path tracer, Overlay controls and Command shortcuts & macros. Feature IDs and saved settings are unchanged.
- Show help text as bullet lists.
- New defaults: selective rendering uses Unlimited, the signal path budget is 65535, entity info shows outlines, names, phases and distances within 128 blocks, and compass, entity and marker overlays show through blocks. Saved settings keep their values. All toggles still start off.

# 1.3.0

- Add a scope event timeline with per-tick order, nested callbacks, block events, channel filters and bookmarks.
- Add optional edge, pulse and idle alerts. Keep client samples, integrated server events and opt-in Carpet TIS microTiming text separate.

# 1.2.1

- Selective rendering now follows the player's block position by default. Choose a fixed activation point or two corners to keep a stationary region.
- Skip unchanged mesh sections when moving the radius and discard translucent faces outside the new region.

# 1.2.0

- Assign multiline command macros to wheel slots and shortcuts. Send all, cycle, pick randomly, fill chat or send at cancellable intervals.
- Use local waits, bounded repeats, messages and stops in Send all and Interval. Check syntax errors by line, review timing and track progress during waits.
- Allow 65536 editor characters, 128 active lines and 1024 characters per local message. Server commands retain the 255 character limit.
- Filter rendered blocks by preset, path or block IDs in a local volume. Hide, isolate or fade blocks without changing interaction.
- Added item merge search boxes to Entity IDs and live signal previews to the container calculator.
- Trace charged conductors, directional inputs, QC and rail links. Scan large paths incrementally. The block budget defaults to 512 and accepts up to 2147483647.

# 1.1.0

- Keep entity IDs and their radius independent of block overlays. Preserve piston, QC and path geometry when targeting a block.

- Separate overlay activation, target content, range and placement. Added smart and custom selection, field reordering and fixed hotbar rows.

- Fit target details to the hotbar width with individual field switches and automatic spacing for vanilla status bars.
- Added overlay modes, temporary visibility controls, block pins and prioritized label placement.
- Shared visible block candidates, limited entity scans to the camera area and cached scope measurements.
- Grouped path settings and added setting search. Unified command and logic controls while retaining direct shortcuts.
- Added calculator handoffs, strict item matching and cancellable background sequence transfers.
- Updated initial visual settings. Saved settings take precedence and feature toggles start off on fresh installations.

# 1.0.1

- Skip the extra topology pass for live paths when no integrated server is available.
- Moved neighbor notifications and nearby rail and dust updates into Signal path settings. The old standalone entry and shortcut row are gone.
- Existing path settings take precedence. If the path has no shortcut, the previous update shortcut and mode carry over. Local M labels use a separate counter from path W labels.

# 1.0.0

- Added in-game help for every feature, observed updates along signal paths, waypoint replay and automatic hotbar selection. Older recordings remain readable.

- Added runtime entity IDs, drop groups G0-G3, group filters and optional movement phase labels.

- Lowered priority labels and separated observed rail and dust state writes from direct neighbor notifications.
- Unified recording and replay with server response checks, disconnect cancellation and disk-backed long sequences.

- Added truth table and Karnaugh map editors with exact two-to-four-input Boolean minimization.
- Added forward and reverse signal tracing, scheduled tick priority hints and neighbor update order. Singleplayer can show local queue snapshots and observed notifications.
- Added block interaction recording, controlled replay and local JSON import and export.
- Added four-channel waveform and logic analysis, edge triggers, pulse measurements and CSV export.

# 0.6.0

- Added a configurable command wheel with named pages, slot swaps and optional direct shortcuts. Existing command scope and confirmation settings apply.
- Added per-feature shortcut modes, conflict warnings and cancellation of pending input on context changes. Existing bindings keep their default behavior.

# 0.5.2

- Draw label backgrounds before text to preserve brightness through blocks. All seven visual overlays now have independent text background opacity controls.

# 0.5.1

- Preserve extended comparator levels, including side inputs and binary labels. Added a configurable signal color above 15.
- Added overstacked container plans, automatic and fixed signal widths, channel splitting and joining, and a steady-state comparator chain simulator.

# 0.5.0

- Added a container signal calculator with mixed stack sizes and reverse lookup by target level.
- Added a redstone signal encoder for decimal, binary, hexadecimal, BCD, Gray and One-Hot.

# 0.4.1

- Read multiplayer lectern levels from observed book pages or an isolated comparator output wire. Discard stale observations on page pulses and unloading.
- Read comparator sources in singleplayer using server snapshots, skipping unopened loot. Keep estimated input and unknown labels distinct.

# 0.4.0

- Added named command bindings with scope, confirmation and conflict checks.
- Added a calculator with session history and integer bit operations, plus a timing calculator with a duty cycle diagram.

# 0.3.1

- Count uninterrupted piston extension and retraction as three block entity ticks (3 GT / 1.5 RT). An optional detail line separates two movement steps from finalization.
- Clarified observer delay and pulse width, hopper locking and cooldown, TNT ignition and fuse, note block and bell events, and jukebox duration.

# 0.3.0

- Fixed powered comparators showing unknown even when their output could be determined. Added shared signal analysis, singleplayer output snapshots and multiplayer estimates.
- Added comparator inputs and output, standalone QC range with migrated preferences, and piston movement previews.

# 0.2.0

- Added four independent visual overlays for block directions, component timing, signal levels and block power.
- Added source arrows, numeric power levels and quasi-connectivity inspection with separate settings.

# 0.1.1

- Switched the manager to compact horizontal tabs with inline gear controls.
- Moved the calculator to Tools and added presets and reversible card order. Model rankings and copied permutations are unchanged.

# 0.1.0

- Added a searchable feature manager, master suspension, keyboard bindings and JSON preferences.
- Integrated the priority calculator from Redstone Priority Calculator 1.0.0.
- Added a source API for toggle, hold and action features and three game language resources.
