# 4.5.0

- The entity data editor now edits your own data and other players'. New buttons under its title choose what it shows: the entity under the crosshair, yourself, or a nearby player from a list. Editing still needs permission level 2 (operator, or cheats on in singleplayer).
- On any server you can change a player's inventory, armor, off hand, ender chest, position, look, game mode, XP, effects, attribute base values, tags and spawn point; each goes out as its own vanilla command. Health, hunger, air, fire and abilities such as flight have no command, so they can be changed in singleplayer and your own LAN world, and are read only elsewhere. Read only values are gray and their tooltip says why.
- Only what you changed is sent, slot by slot, so items the player uses while you edit are not put back or duplicated.
- The entity data editor can make one existing entity ride another, players and yourself included: show the first and press Passenger, then show the second and press Ride this. The new Entity riding shortcut (no default key) does the same with the crosshair: press at the passenger, then at what it rides; aiming at no entity means yourself. Vanilla servers do not let anything ride a player; it works in singleplayer, your own LAN world and servers with a mod that allows it.
- Value hints now explain game modes, effect levels and durations, and a few other values.
- The entity, block and item data editors look calmer: choices are a strip of tabs with the chosen one underlined, value fields keep a faint edge until you point at them, and Apply is filled only while there is something to send. The strip before the entity's name has the color of its outline in the world, and the player list shows faces.
- The two JARs share one version, so update OrigoBlack together with Origo.

# 4.4.0

- Elytra experience has a new flight HUD, drawn in lines of its own instead of the game's font. Two square panels stand in depth at the lower left and right: speed, a graph of the last seconds and the firework hold on one, altitude, an artificial horizon and the speed stages up to the hyperspace jump on the other. Around the edges are a compass, a gauge of how fast your speed grows or falls with the distance flown, a ladder of heights and a cockpit frame. The gauge warns you when the elytra or the rockets run low.
- First person adds faint lines on the real horizon; third person makes everything smaller and keeps the space round your character clear. The HUD unfolds as a flight begins, lags behind your turns, takes on the trail's color and glitches at the sonic boom.
- The wind-up to the hyperspace jump is longer and builds up more. It starts at 40% of the jump speed instead of 80%, and always takes at least 4.5 seconds. Rings of light form just ahead and widen until you fly through them, and in third person see-through white balls of air shrink onto you, both more often the faster you go. The view closes in, rushes in close right before the flash, and snaps out wide into the tunnel.
- From about Mach 1399, where the trail turns white, a flyer shines as a four pointed star whose points grow longer with speed. You do not see your own in first person.
- New settings in Elytra experience's appearance settings: Star glow, HUD motion (0 keeps the HUD steady), Center attitude lines, and Edge instruments and frame. Your other settings stay as they are.
- The jump still flashes brightly; turn Hyperspace jump off, or lower Jump strength, if that bothers you.
- The two JARs share one version, so update OrigoBlack together with Origo.

# 4.3.0

- Elytra experience: add the hyperspace jump, at Mach 8000 by default. From 80% of that speed the charge builds: stars gather ahead, the view tightens and a hum climbs. Reaching it pulls the whole frame toward the point you fly to, the stars stretch into lines, rings of light rush past, and a blue-white flash with a blast louder than the sonic boom opens the hyperspace tunnel. Dropping below 85% of the speed brings you back out with a flash of its own.
- The tunnel lies along your flight, not your view: with free look or the camera pulled back you see it from the side or looking back too. Your trails and their lightning stay visible over it, and in third person the space around your character stays clear.
- It replaces the space collapse, whose two settings are gone. Its own are in Elytra experience's appearance settings: Hyperspace jump turns it on or off, Jump strength sets how strong it looks, and Jump Mach sets the speed it jumps at. It flashes brightly; turn it off, or lower the strength, if that bothers you.
- The jump is an effect only: it changes neither your speed nor where you fly.
- The two JARs share one version, so update OrigoBlack together with Origo.

# 4.2.0

- Elytra experience: on a multiplayer server your speed still stays under Mach 1 (314 blocks per second), unless the server runs High Speed Chunk Guard 1.1.0 or newer and opens a speed with its `client-speed-limit` setting. Origo then takes that server's limit instead, or no limit at all, while your own Speed limit still holds; without it nothing changes. Limit speed to map loading stands aside on such a server, since the server sends no terrain along a fast flight.
- High Speed Chunk Guard 1.1.0 is released with this version: `client-speed-limit`, off by default, tells players' Origo how fast they may fly on the server, `-1` for no limit. It holds only where players are parked, so the Nether keeps Mach 1 by default. An existing settings file does not gain the new line by itself; add it to use it.
- For contributors: AGENTS.md and CONTRIBUTING.md now say that Origo may read a permission a server offers on its own, as long as nothing changes without it.
- The two JARs share one version, so update OrigoBlack together with Origo.

# 4.1.1

- Elytra experience: the stacking firework boost is rebalanced. The first few fireworks add only a little over vanilla, then each adds more than the one before; on a multiplayer server about 17 flight duration 3 fireworks in a row take you to 300 blocks per second, within the server's limit. A longer flight duration adds more: duration 3 adds three times duration 1, as it takes three times the gunpowder, and longer durations made with commands keep adding more. A firework with a negative flight duration, which vanilla burns out at once, no longer adds speed.
- New Elytra experience defaults: much stronger sonic boom distortion, a wider view with speed, stronger fisheye and space collapse, lighter radial blur, speed lines and trail glow, a smaller firework push kick, and a third person camera that starts farther back but pulls back less with speed; the wings level by themselves after a roll. Hyperspeed cruise now starts at Mach 2 and the auto pitch lock at Mach 6, and Speed limit starts at 3,000,000 blocks per second when turned on. Limit speed to map loading is now off by default; turn it on before fast singleplayer flights where the cruise cannot run, such as the Nether.
- A config saved by 4.1.0 keeps its values. To take the new defaults, press Reset in Elytra experience's settings (it also resets the feature's hotkey, trigger mode and switch).
- The two JARs share one version, so update OrigoBlack together with Origo.

# 4.1.0

- Add Elytra experience, in the General tab: effects, camera, a flight HUD and sounds for elytra and riptide flight. It brings a jet plume and wingtip contrails, a vapor cone near the speed of sound, Mach diamonds, a sonic boom with shockwave rings and a screen ripple, a shock wave standing in front of you past Mach 1, heat haze and, from Mach 6, a plasma glow; the trails glow and change color with Mach. The view widens with speed, with fisheye, radial blur and speed lines, and the third person camera pulls back. You see the effects on other flying players too.
- Flight controls: 360 degree barrel roll flight (W and S pitch, A and D roll, so loops and inverted flight work), or aircraft controls with the mouse rolling the body; free look, camera distance keys, and a pitch lock that holds the up and down angle of your view while gliding.
- Stacking firework boost: each firework adds speed on top of the speed you have, so fireworks used one after another keep stacking. On a multiplayer server your speed stays under what the server accepts, and Speed limit sets a limit of your own. In singleplayer, Limit speed to map loading keeps the game from stuttering, Hyperspeed cruise (singleplayer and LAN host only) stops the built-in server from loading the map past Mach 3, and holding sneak brakes.
- Flight sounds replace the vanilla elytra wind: quiet at take-off, louder the faster, and past the speed of sound a shriek that climbs with speed. Onlooker sounds give other flyers a Doppler shift and booms that arrive late.
- Every part has its own switch or strength in the feature's settings, and the feature starts off like the others. With Riptide MACH installed it stays off, so the effects are not doubled.
- For servers that allow very fast flight: High Speed Chunk Guard, a server mod released with this version, stops following a player who flies too fast, so the server loads no chunks along the way. Origo does not need it. See [high-speed-chunk-guard](https://github.com/YuYue71/high-speed-chunk-guard).
- For developers: `Setting.step(value)` gives a number setting a fixed slider step, and a setting can have an extra tooltip line under the translation key `mc.feature.<id>.<setting>.hint`. See [the API](docs/feature-api.md).
- The two JARs share one version, so update OrigoBlack together with Origo.

# 4.0.1

- OrigoBlack's tab is titled OrigoBlack in every language.
- Origo itself is unchanged. The two JARs share one version, so update both together.
- For contributors: the repository now has [AGENTS.md](AGENTS.md) and a contribution guide in Traditional Chinese ([CONTRIBUTING.md](CONTRIBUTING.md)), shared by people and AI assistants.

# 4.0.0

- Some features now come in OrigoBlack, an optional add-on released beside Origo as its own JAR. To keep using them, put the OrigoBlack JAR of the same version in `mods` next to Origo; their switches, settings and keys carry over. Without it the settings screen has five tabs.
- With OrigoBlack installed, anyone can choose whether its features need permission level 2: `/origo restrict off` lifts the restriction, `/origo restrict on` brings it back and `/origo restrict` shows the state. It starts on, and the choice is kept in `config/origo/origoblack.json`.
- Action recorder moves to the Tools tab, after the redstone scope and event timeline. Its settings and keys stay.
- Auto reconnect's help, the search hint and the note block stage's hint no longer name features Origo does not include.
- For developers: an add-on mod can join Origo through the `origo` entrypoint (`OrigoAddon`), with its own features, a tab of its own and a way to hold its features back. See [the API](docs/feature-api.md).

# 3.1.1

- The pearl cannon calculator searches nearby feasible TNT counts first, keeps coordinates across screen changes and preserves launch height in PCRS exports.
- Quick panels track the mouse button that started a drag and scroll the destination panel. Search, change indicators and group resets include nested settings.
- Block data shows total and strong power separately when they differ. The help explains live readings and nominal delay.
- Item edits stop if the stack changes. Entity data clears stale replies and refreshes after a write or a change of permissions.
- Biome borders refresh after large moves and warn when lines are cut off. Nearby entity counts skip unnecessary work when hidden.
- Keep note block pitch runs once per press. Release and press again to repeat. An interrupted cycle can leave the pitch changed.

# 3.1.0

- The mod is renamed from Modular Circuit to Origo (原初 in the Chinese documents), with the mod ID origo and the file origo-<version>.jar; the game shows the name Origo in every language. Its folder moves to config/origo: the first start copies the whole config/modular_circuit there, so settings, keys, commands, songs, books, sequences and pearl cannons carry over, and the old folder is left as it was. /origo opens the menu and /origo cancel stops a macro; /modularcircuit still works. A Modular Circuit JAR left in the mods folder is skipped, so only Origo loads.

# 3.0.0

- The block, entity and item data editors' panels can be dragged by their title bar, as the quick panels, and pulled longer by their bottom edge to show more at once; right click either to put a panel back. The place and length are kept.
- All three data editors have a Send at once setting, on by default: a switch, a button, a pick from a list and Enter in a field send right away; with it off everything waits for Apply. Each typed value has a line under its field saying how to write it, and the lists that open under a field (enchantments, effects, ids) scroll with the wheel through every match.
- Block data editor: the list shows every key the block can have, like the entity data editor, the ones it lacks faint until you set them: flags are switches, ids suggest as you type, and a container's item slots take what you hold with Hand or are emptied with a cross. + on a container's Items puts the item in your hand, or a copy of the last one, in the first empty slot instead of copying the last item's slot; Shift + click fills every empty slot.
- Pearl cannon calculator follows the main features of Pearl Calculator RS (PCRS): vector (3D) cannons with a vertical TNT spot and its own limit, a bit template (the dispenser group sizes both colours share, a side for each two-bit code and which colour comes first) that gives the bits to set under the answer and says what is wrong with a template, PCRS settings files on import (with or without its bit template) and Export PCRS, a tick range, an optional target Y with a Y-plane intercept, the muzzle Y to use a cannon recorded at another height, and an F3+C button that fills the target from the clipboard. Simulate also shows the closest the pearl comes to the target, the face of the target block it enters by and its highest point. The flight now follows Minecraft 1.20.4's own code (its explosion distances in double precision and its drag and gravity constants), so results can move by a fraction of a block; with the Y-plane intercept the landing is where the game puts you, the last position before the pearl goes through the plane. Calculate TNT also lists every choice within Max offset in a long shot, where one TNT moves the landing less than a block (it used to try only a few counts around the exact answer). Settings files keep PearlCalculatorCore's format, with the new settings added beside it.
- Cursor mode is now a feature of its own in the General tab instead of sitting under Quick panel, since it serves the block and entity data editors as well; in a container screen, hold it and left click an item to lock the item data editor on that slot. A key you already bound stays.
- New tabs in the settings screen, drawn up with the players of the private servers the mod is made for: Visuals, Assist, Vanilla fixes, Tools, General and Cheats. Features keep their settings and keys; only where they are listed changes. The Visuals tab opens first.
- Signal edge alerts are listed under Redstone scope and Auto elytra under Elytra / chestplate swap. Each keeps its own switch and key.
- Renamed: Knockback control is now Anti knockback (防擊退 in Traditional Chinese, 防击退 in Simplified Chinese), Kill aura is now 殺戮光環 in Traditional Chinese (杀戮光环 in Simplified Chinese; 自動攻擊 and 自动攻击 still find it in the search) and Overlay appearance is now Visual style (通用視覺外觀, 通用视觉外观). Safe walk keeps its English name and is now 偽潛行 in Traditional Chinese (伪潜行 in Simplified Chinese).
- Cheat tiers are gone: there are no more Vanilla assist, Information and Action tiers or locks, and what they saved is dropped. A feature a lock held back runs again if its switch is on.
- Signal strength, Power state, Comparator readout and Component delay are removed. Two of their readings move to the block data editor, read only, in a new Redstone readings section under the block's state: the power the block receives, strong or weak as vanilla gives it (unlike Power state, a redstone block beside a stone no longer counts), and a component's nominal delay in GT and RT (hover a piston's delay for its stages). Their settings and keys are dropped. Quasi-connectivity (QC) stays, now listed after Update ranges.
- Add Keep note block pitch (Vanilla fixes tab): a right-click on a note block still plays it and triggers an observer watching it, but the pitch stays. The one click is sent as 25 uses in the same tick, so the note goes all the way round and back; the server merges the sounds into one at the original pitch. If the uses reach the server across two ticks the observer pulses twice and two notes sound, and a server plugin that limits packets may drop some and leave the pitch changed. Sneaking with an item and a head on the top face work as in vanilla, and Notebot is not affected.
- Add Biome borders (Visuals tab): lines at your height, or at a fixed height you set, around the connected area of the biome you stand in, within a scan radius (64 blocks by default, up to 128), through blocks by default; blue where another biome starts, gray at the edge of the radius or of the loaded chunks. Biomes are stored in 4x4x4 cells, so borders are jagged, and only one layer is shown; at your height the lines stay put while you walk or jump and move once your feet are 3 or more blocks above or below them. A line at the top right gives the biome name in the game's language, the size of the area and its Y.
- RGB, the color mode that used to be called RGB cycle (flashing), now has an RGB effect and an RGB speed in every overlay that draws frames or lines: cycle and flash (the look it had, and the default), smooth cycle, breathing, strobe (one color at a time, on and off), wave (the colors roll through space) or color jump (seven colors in steps), at 10% to 500% of the base pace. Visual style can set one effect for every overlay and scales their speeds.
- Entity info can show a nearby entity count: a small line at the top left with the entities within its radius by kind (players, hostile, passive, other mobs, items, other), whatever the entity filter, you excluded. It is on by default.
- Add Entity data editor (Visuals tab): a panel at the side of the screen shows the data (NBT) of the entity under the crosshair, like /data get entity with an interface, with names in the game's language; it stays on the entity after the crosshair leaves it. Anyone can look: singleplayer, your own LAN world and permission level 2 show all the data, and another server without permission shows only what it sends every player (position, health, name, equipment and the like). Editing needs permission level 2. The list shows every key that kind of entity can have, the ones it lacks faint until you set them: flags such as Invulnerable, No AI and Silent are switches, ids such as effects and attributes suggest as you type, + on the effects searches what to add, held items, armor and a saddle take the item in your main hand with Hand or are emptied with a cross, passengers are picked from the mobs that have a spawn egg and summoned riding the entity at once (aim at a passenger to edit it), and names take & codes (&c red, &l bold) with a toolbar that puts bold, italic, a color and the rest on the selected text, so no JSON is needed. A switch, a button, a pick from a list and Enter in a field send at once, as vanilla data and item commands for only the keys you changed, one per tick; the entity is read back to say what the game kept. Player data cannot be changed, as vanilla refuses it.
- Add Item data editor (Visuals tab): beside the inventory, chests and other container screens, a panel shows the data (NBT) of the item under the mouse; hold Cursor mode and left click an item to lock the panel on it (the foot of the panel says how). The list shows every key that kind of item can have: the name and lore take & codes with the same toolbar and show what the game draws (upright unless you ask for italic), enchantments and effects are added from a search, a block item such as a chest or shulker box lists the contents and other data it places, an armor stand, spawn egg, item frame, painting or boat lists the entity it makes (an armor stand's arms, say), and a switch, a button, a pick or Enter sends at once. Items in your own inventory (hotbar, inventory, armor and offhand) can be edited: in creative mode the slot is replaced directly, with no permission (64 items at most); in survival it takes permission level 2 and one /item replace command within the 256 character chat limit. Items in containers are read only. Copy command gives the item as a /give command.
- Riptide without water no longer protects you from fall damage: you land as you would after a launch in rain. Riptide boost still protects you after a boosted launch.
- Fix Details on a quick panel opening the settings screen at the top of the tab instead of at its feature, once the feature sat further down the list.
- Add the cheat restriction, which goes by your permission level alone: below permission level 2 (the level that allows commands such as /gamemode) the Cheats tab is hidden, also from the search, the Keys tab and quick panels, and its features pause, keeping their switches and keys, and a key on one does nothing (nor does it block a shown feature bound to the same key); level 2 or higher brings them back. A recording or replay of actions stops at once when the restriction takes over.

# 2.4.0

- Add Block data editor (Redstone tab): a panel at the side of the screen shows the state and block data (NBT) of the block under the crosshair or at typed coordinates, like F3+I with an interface, with state and data names in the game's language (hover for the raw name) and values as they are. Anyone can look: singleplayer and your own LAN world show all the data, and another server without permission shows only what it sends every player (signs, banners, heads, spawners and a few more, not what containers hold). Editing needs permission level 2 (cheats on in singleplayer, or operator on a server): cycle state properties with a click, type values in place (they keep their type), add and remove list elements, or edit the raw text, where a /setblock line copied with F3+I can be pasted. A container signal helper writes exactly the items a container needs for a target comparator signal. Apply sends vanilla setblock and data commands one per tick, each within the 256 character chat limit, and reads the block back to say what the game kept or refused; Restore puts back the block as it was before your first apply, and Copy command puts the whole block on the clipboard. Hold Cursor mode to use the panel with the mouse while you keep moving. A value too long for one chat command has to go through Copy command and a command block, and only blocks are supported, not entities.
- Show with cursor is now called Cursor mode and is the one cursor key: besides the quick panels it brings up the block data editor's panel while the editor is on. Let go of it while typing in a field and the cursor stays until you press the key again. A key you already bound stays.
- Container search is now called Rummage (翻箱倒櫃 in Traditional Chinese, 翻箱倒柜 in Simplified Chinese). Its settings and keys stay as they are.
- Rummage takes item names: an item's whole name in the game's language (Nether Quartz, 鑽石) means exactly that item, the way an id does, so Nether Quartz no longer also finds Nether Quartz Ore and 鑽石 no longer also finds 鑽石劍 (Diamond Sword); start with ~ to find every item whose name contains the text. Ids still work.
- Fix Rummage's auto open opening the same containers again and again: it now opens each container once. Barrels were opened over and over because their lid counted as a change, data older than the stale time was opened again, and walking away or visiting another dimension forgot everything. What was read is now remembered for the whole connection (it turns amber once it may be out of date; open the container yourself to update it, or turn the feature off and on to read everything again).

# 2.3.0

- Add No slowdown (Movement tab): walk through cobwebs, sweet berry bushes and powder snow at full speed, and ignore the slowing of soul sand and honey blocks, the bounce of slime blocks and the slide down honey walls, each with its own switch. A vanilla server accepts walking and sprinting speed through cobwebs; anything faster is pulled back.
- Add Fluid freedom: no water drag, no buoyancy and no swimming, so you walk on the bottom at land speed and jump from it as on land, and water currents stop pushing you. Lava is off by default.
- Add Blink: a key that moves you up to 64 blocks at once, stopping before blocks. The screen jumps straight to the end while the server is told in small steps over the next few ticks. By default it goes level along your facing, or straight up or down when you look 45 degrees or more up or down; it can also stay level or follow your exact look. Through blocks (off by default) lets a straight up or down blink pass floors and ceilings in survival, about 4 blocks thick (going up you end standing on the highest block passed), and any blink pass walls in creative, as a vanilla server accepts; never below the world's bottom. A blink going down keeps you from fall damage. Steady mode stays within what a vanilla server accepts. Forced mode tells the server about 20 blocks in a single tick by sending several moves at once; servers with movement checks or plugins may pull you back, kick or ban you, so use it only where that is allowed.
- Add Freecam (Display tab): your view leaves your body and flies freely while the body stays put, passing through blocks. Choose whether the movement keys fly the view or walk the body, which then turns with the view; a Switch control key flips between them. Left and right click build, break, attack and open, done by your body, at the view's crosshair or at the body's own: with the view's crosshair only targets the body can reach count (a vanilla server measures reach from the body), targets out of reach get a grey outline and ignore clicks, and the body turns to what you click; with the body's crosshair the body works on what it faces however far away the view is, outlined white. By default clicks follow the body while the movement keys walk it, and the view otherwise.
- Entity info reaches farther: its radius and tracer radius go up to 512 blocks (were 128). Far players still show only as far as the server sends them, which on a vanilla server is (its view distance - 1) x 16 blocks, at most 512; distant terrain mods such as Voxy or Distant Horizons draw land only and do not bring farther players into view.
- Search in the settings screen also finds features by common names, such as xray, esp, freecam or killaura, in English and Chinese, and several words separated by spaces must all match. Settings are found by their names only, no longer by internal ids, so a search for xray no longer lists twenty "show through blocks" options.
- Add cheat tiers (General tab): every feature is Vanilla assist, Information (tagged Info: x-ray, entity info, freecam and others that show what you could not see from where you stand) or Action (tagged Action: movement, combat and automation). Information and Action can each be locked: a locked tier pauses its features and keeps your choices, its keys only say why in the action bar, and its rows in the quick panels turn faint. Both are unlocked by default. The tiers are a guide only; what a server allows is up to the server.
- Add Pearl cannon calculator (Redstone tab, with the calculators), built on PearlCalculatorCore by LegendsOfSky (MIT). Set up a cannon once on the Edit cannon page (its four TNT corners, pearl, offset, red start corner, TNT limit and dispenser groups; the corners and the pearl can be filled in from the game), then the main page needs only the target x and z (from your position or the crosshair): Calculate TNT lists every red and blue amount that lands within the chosen offset, the suggested one on top, sorted by a weighted score, offset, tick or total, and Simulate gives the flight tick by tick with its chunk. Cannons are saved, and settings files from PearlCalculatorCore (old and new formats) import from the clipboard or a folder and export to the clipboard. Custom FTL keeps the earlier two TNT stack calculator, ported from Pearl Calculator of DichuuCraft's Pearl Canon project by Hadron67 (MIT).
- The interface background is darker by default (brightness 30, was 50). A brightness you already chose stays as it is.

# 2.2.0

- Add quick panels, a ClickGUI that holds only the features you pin: click the pin icon on a feature row in the settings screen and choose one of up to 6 panels (up to 20 features each), which you can name. Hold the Show with cursor key to bring up every panel with a mouse cursor while you keep moving (the camera waits), and release to hide them; turn on Quick panel to keep them on screen. Left click switches a feature or opens its tool, right click shows its common settings (switches, sliders, choices and colors) and Details opens its block in the settings screen. Drag a row to reorder it or into another panel, drag a title to move that panel and click it to fold. Panels can be 60 to 260 px wide; in a narrow one each setting's control sits under its name. Neither key is bound by default.
- Plainer look for the settings screen, the quick panels and the tool screens: square corners, text with the game's own shadow, check boxes instead of sliding switches and grey controls. Colour is kept for content: the game's yellow marks the key being recorded, sounding keys and notices, and the game's green and red mean good and bad. The blurred background stays and can still be turned off.
- Interface settings at the end of the General tab: background brightness (dark grey by default, 0 is near black), an accent color for ticked boxes, sliders, tabs, focused fields and panel titles, and a rainbow accent: a slowly flowing gradient that runs across panel frames, field borders, tooltips, tabs, sliders and the marks on them.
- Gamma override past its real limit: the picture stops getting brighter at about 1200% (about 1600% while a boss darkens the sky), so from 2000% on the world washes out to white instead, quickly at first and more slowly the higher it goes, all white at 100000%, a small joke for anyone who drags the slider to the end. The hotbar and menus stay visible, so the value can always be turned back down.
- The master switch is now `Y` alone (was `Y + X`) and acts when Y is released, so `Y + C` still opens the menu without switching everything off. Any shortcut that starts a longer one works the same way. The redstone priority calculator has no default key any more (was `P`). Keys you already have stay as they are.
- Overlays make far less garbage per frame: lines and frames no longer create temporary objects, so with every overlay on a frame allocates less than half as much as before (fewer garbage collection stutters). What is drawn is unchanged.
- Elytra cruise hover on a server crashes into a nearby wall less often: after the crash guard ends a glide, it keeps following the speed the server still carries, and the elytra opens again only once a restarted glide would not reach the wall. A hover that faces a wall within about 2 blocks can still take a hit now and then.

# 2.1.1

- Fix gliding along a wall folding the elytra and dropping you: the wall crash guard of No fall damage and Elytra Cruise read every side touch as a head-on crash and ended the glide. It now only acts on a hit the server's glide would really take, the way the server moves the player.
- After the wall crash guard ends a glide (flying straight into a wall), the elytra opens again by itself once you no longer push into the wall, so you drop a few ticks instead of falling to the ground; at most 3 times in a row, never after a double tap fold or during a hover.
- Switching Notebot off also switches its stage off, so a build or cleanup no longer goes on after the main switch is off.

# 2.1.0

- Notebot plays text songs, Note Block Studio (`.nbs`) and MIDI (`.mid`) files from `config/modular_circuit/notebot/`. Text songs take note names (`C4` is middle C) or note block pitches with optional instruments, chord symbols such as `[Am7]` or `[C/E]4`, arpeggios (`~1`), transposing, and times in game ticks (rate set with `@tps`), milliseconds (`@ms`) or beats and bars (`@bpm`, `@meter`). Songs from 2.0 still play.
- Notes outside an instrument's range move to another instrument that covers them, then by octaves, and are skipped only when neither works; both steps can be turned off. The instrument setting can ignore the song's instruments and use any note block. MIDI drums map to the drum instruments, programs map to note block instruments, sound effects are skipped and a setting skips quiet notes.
- Tuning keeps blocks already on the right note, needs the fewest clicks for the rest and, with too few blocks, keeps the most used notes; chat lists how many blocks each instrument is missing and which block goes under them. When a song uses several instruments, the marks name the instrument. Marks show blocks still to tune (red), tuned (green) and just struck (orange), with optional note names. Settings add an arpeggio step for chords.
- Songs screen (**Open** on the Notebot row): create, edit, rename, delete and choose songs in game. The editor numbers lines, marks lines with problems and shows notes, blocks needed and length. NBS and MIDI files open as a read-only summary and convert to an editable text song.
- The songs screen has a **Play** button for the chosen song, and the Notebot, stage and keyboard help now starts with numbered steps. The stage says in chat what to do next and which key (or button) builds it.
- Song setup (**Setup** in the songs screen): move each part of a song (text song instruments, NBS layers, MIDI channels and drums) to another instrument or mute it, and transpose the song. A moved part keeps its key and stays on the chosen instrument. A table shows the notes each instrument needs, the blocks in reach and the block that goes under it. Saved per song in `config/modular_circuit/notebot/songs.json`.
- Add Notebot: keyboard, a 25-key piano screen that plays the note blocks in reach from the keyboard or mouse, with chords and three layouts: one instrument, layered (each key plays every chosen instrument) and split (a low and a high instrument). Tune as keyboard tunes every instrument of the layout.
- Add Notebot: stage, which plans note blocks for the selected song around where you stand and outlines them by instrument. A key builds them from your inventory, or in creative from the creative inventory already tuned, and Notebot can start the song when it is done. The stage is remembered per song and world, can be planned again where you stand, and a clear key (pressed twice) breaks only the blocks it placed. Nothing goes next to redstone components and sand or gravel bases need a block underneath.
- Notebot and its keyboard also tune in creative, then wait: a creative hit never makes a note block sound (the server treats it as breaking, also with a sword), so the song starts once you switch to survival.
- Fix text settings showing only the end of their value (a song name read as "xt") until clicked.
- Every overlay's appearance settings have a line width, and Overlay appearance has a line width scale for all of them. Thin guides such as entity tracers and inset frames can be widened too, and block frames such as signal path and piston preview boxes follow the line width as well. Wide outlines join cleanly at the corners, an edge shared by two touching boxes is drawn once, and the glow fades out softly instead of crossing at the corners.
- Elytra cruise: a quick double tap of jump while gliding or hovering folds the elytra; the fall that follows is protected until you land. The tap window can be set.
- Fix Trajectories in first person: the predicted line starts at the held item instead of rising from the bottom of the screen into the crosshair. The predicted landing is unchanged.

# 2.0.0

- New settings screen: a compact near-black glass panel with six broad tabs (Redstone, Display, Features, Movement, Combat, General), flat lists without nested folding, bordered controls, a draggable scrollbar and search from any key. Click a row to open its description, key and settings; Appearance and Advanced settings stay folded. Right-click a setting to reset it; the tooltip shows its range and default. The frosted background can be turned off at the bottom of the General tab; without it the panel turns nearly opaque over a lightly tinted world.
- Clearer feature names, for example Selective rendering (was Block render filter), Signal encoder & multiplexer and Overlay focus (was Solo view).
- Add Overlay appearance to restyle every overlay at once (opacity and background scale, see-through, frame shape, color, glow) and a performance monitor with per-feature cost.
- Area scans now rescan on block changes instead of a fixed timer. Higher limits: gravity previews up to 64 blocks, motion vectors up to 128 and signal path budgets up to 1,000,000.
- Client only. The optional server component, its handshake and every server permission rule of 1.5.1 are gone, so `modular-circuit-<version>-server.jar` and `config/modular_circuit/server.json` can be deleted from servers. Hunger reduction and every combat feature work from the client alone. Effect saver and Speed mine's Haste work only on the integrated server (singleplayer or a hosted LAN world).
- Every automation timing setting is in milliseconds, and typed values accept `250`, `250ms`, `2gt`, `1rt` or `0.5s`. Old tick and second values convert automatically. Shortcuts now also fire while movement and other game keys are held, which fixes the Safe walk bypass key.
- Weak network handling: inventory swaps wait for the server, repeated server corrections stop movement fixes, and command macros pace themselves on servers.
- Add ground movement: Safe walk, Speed, Spider, Step and Auto mount. Speed goes up to 255 times without widening your view, and step height up to 255 blocks. Auto mount uses millisecond timing.
- Add High jump (up to 255 blocks), Water walk (water, optionally lava or every liquid, flowing and waterlogged included) and Client timer. Client timer speeds up the whole game clock: in singleplayer the world runs faster with you, on a server only your client does, held at 1.4 times while you break a block. It keeps working with mods that take over the frame timing.
- No fall damage is a standalone feature. Flight, elytra cruise, riptide boost, riptide without water and spider protect you from falls automatically, so their fall protection settings are removed. Elytra cruise flies up to 50 blocks per tick horizontally and vertically, ends the server's glide before it crashes into a wall, so you take no crash damage even without No fall damage (a steep dive can still crash, as can, now and then, a hover on a server that faces a wall within about 2 blocks), stops before the elytra breaks and has a hover mode that holds you still in the air, also with a screen open, until you press a movement key, jump or sneak (up to 50 blocks per tick). On a server the hover keeps the glide there and opens the elytra again after the crash guard ends it; in singleplayer it ends the glide instead, so nothing can crash and the elytra does not wear; Server limit keeps cruise and hover under the vanilla movement check on servers. No fall damage can also block elytra wall-crash damage. Riptide without water uses millisecond timing.
- Add building and mining: Block sync markers, Air place, Scaffold, Fast use, Ghost hand, Reach, Speed mine, Regrow mine and Vein miner. Automated building never touches redstone components.
  - Scaffold predicts where you will step and works with air on both sides. Air place needs no authorization.
  - Fast use has no item list, uses millisecond intervals for using and for breaking (no pause between broken blocks, also in creative), repeats while you hold use and releases bows, crossbows and tridents after their charge time. Rapid fire is merged into Fast use and its settings migrate.
  - Vein miner and Regrow mine work in survival.
  - Speed mine's Haste goes up to 128, its boost option is now Early finish, and a new break cooldown option shortens the pause between blocks.
  - Block sync marks broken blocks until the server confirms them.
- Add site work and templates: Liquid filler, Spawn proofer, Auto sign, Book bot, Auto name tag and Auto fish. Spawn proofer has a block type option. Book bot manages texts in game, with files in `config/modular_circuit/books/`.
- Add routine and connection tools: Auto reconnect, Auto log, Tick monitor, Connection diagnostics, Portal screens, Anti AFK, Hunger reduction, Effect saver and Notebot. Notebot tunes and plays with direct packets (survival only) and has tempo, tune delay and start delay settings.
- Add combat features: Hitboxes, Kill aura, Criticals, Aim assist, Crystal aura, Bed aura and Anchor aura. None of them needs server support.
  - Kill aura reaches up to 6 blocks and has a group attack option.
  - Aim assist (formerly Bow aimbot) switches each bow, crossbow, trident or throwable on separately, follows vanilla per-tick ballistics with target lead, and keeps its lock-on in crowds.
- Add Container search (Display tab): marks containers holding the items you set as you pass, through walls, counting items inside shulker boxes and bundles. Singleplayer and LAN hosts read the integrated server. With permission level 2 it queries block NBT like F3+I, silently. Elsewhere it remembers containers you open, with an optional auto-open of containers within about 5 blocks (off by default; other players see it and piglins get angry), several at a time with no pause by default. The radius goes up to 64 blocks. Never opened loot chests stay unknown.
- Add Update ranges, which shows the block update positions of redstone components. Its counts label is one of the overlay control fields, beside the other overlay labels.
- Signal path follows vanilla rules for powered and activator rails (8-rail reach) and has an observer chain toggle that also passes unpowered observers, drawn as orange pulse paths. Explosion preview marks the blocks that will be destroyed with inset boxes, exactly as vanilla. Entity info shows owner names (also of offline owners, through a local name cache, the singleplayer server or a Mojang lookup), who threw a drop, compact coordinates and 1 px tracers that fade with distance; its labels never overlap and identical entities close together can share one label.
- Command macros preview the expected range before running, outline the result afterwards and complete commands with TAB in the editor, which also shows the remaining arguments, what the current one expects, the keywords that can follow (mod commands included) and descriptions of vanilla commands.
- Settings renamed for consistency keep their saved values, for example alpha is now opacity.
- Fix a conflict with Tweakeroo's portal screen tweak.
- Auto reconnect and connection diagnostics also work when another mod replaces the disconnect screen.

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
