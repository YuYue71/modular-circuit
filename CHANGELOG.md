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
