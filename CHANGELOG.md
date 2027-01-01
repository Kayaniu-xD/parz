# Changelog

What changed in each version of Parz, newest first. The text of a version is also the description of its GitHub release and of its post in the Discord channel #mod-updates. One line per point: GitHub and Discord show every line break.

## 1.0.241

### Fixed
- The Custom Pets Menu no longer takes over the "Pets" category of the Forge, the normal Forge menu shows there again.

## 1.0.240

### Fixed
- The Custom Storage Menu no longer opens over the Forge slot menu ("Select Process"), the normal menu shows there again.

## 1.0.239

### New
- Death message: when a mob kills you, the chat message "You were killed by ..." now uses your mob names (/pz mobname), also the mob in it.
- /pz deathmsg <text> replaces the whole death message by your own text ({mob} = the killer, &c style color codes work). /pz deathmsg off goes back to the normal message. Can be turned off in /pz > General > Death Message.

## 1.0.238

### Improved
- All Parz files (settings, key, caches, icons) now live in one folder, config/parz/. Old files in config/ are moved there automatically at the first start.

## 1.0.236

### New
- Parz now updates itself before the game starts: if a newer version exists, it is downloaded, swapped in and the game restarts by itself (Prism/MultiMC), so the game only runs once Parz is up to date. A separate loader jar is no longer needed.

## 1.0.235

### Fixed
- All Parz menus (/pz, pets, storage, dashboard, HUD editor, item/name/color/armor screens, player view) can be clicked again on Minecraft 26.3.
- Fixed a crash when clicking before the game had finished loading (introduced in 1.0.232).

## 1.0.232

### Fixed
- The buttons of the custom pets menu can be clicked again: a click on the book is now taken before other mods can take it away.
### New
- Parz Loader: a tiny optional extra mod (parz-loader.jar on the website and in every release) that keeps Parz up to date by itself.

## 1.0.231

### Removed
- The Voidgloom Seraph "Clean Beams" feature, its setting and the /pz beams command are gone.

## 1.0.230

### Fixed
- Custom names with hex colors (per-letter colors) are no longer white in the SkyblockerAddons tab list.

## 1.0.229

### Fixed
- Custom names now show in the tab list of SkyblockerAddons (the one Lunar Client users see on SkyBlock), with the player head kept.
- Cleaned up the Skyblocker tab hooks from the last releases (they were not the tab list that was drawn).

## 1.0.212

### Improved
- /pz tab also shows what Skyblocker's fancy tab list passed to Parz (how many lines, which ones were changed), to find out why a custom name is not shown there.

## 1.0.211

### Fixed
- Custom Names now show in all widgets of Skyblocker's fancy tab list (island, players, guests and more), not only in the player list.

## 1.0.210

### Fixed
- Custom Names now also show in the fancy tab list of Skyblocker.

### Improved
- /pz tab also tells if the tab list of the game is drawn at all and which tab/HUD mods are loaded, to find out which mod draws your tab list.

## 1.0.209

### Fixed
- Custom Names above heads: the name now changes inside the name tag, so a score or an icon next to it (like the skull of a dead teammate) stays.
- Custom Names also work in the tags of other named entities (armor stands like a dead teammate in a dungeon), not only in real player tags.

## 1.0.208

### New
- Your custom names are saved for your personal key (/newkey in Discord): your name look, your presets and your mob names. On another PC, after a new install or after a new /newkey they are there again.
- It saves in the background (within a minute after a change); a copy of what a sync replaces is kept in config/parz-names-backup.json. Not for the shared key.

## 1.0.207

### Improved
- Custom Names now win over the name changes of other mods: the Parz name is put in last (chat, tab list, scoreboard, name tags and SkyHanni's tab list).

## 1.0.206

### New
- Mob Names: give mobs a name of your own, like the Diana mobs. /pz mobname add Minos Inquisitor = Mini replaces the words in the name tag over the mob (level and health stay), only on your screen.
- /pz mobname list, remove <name> and clear manage your mob names; "&c" style color codes work in the new name. Switch it off in General: Mob Names.

## 1.0.205

### New
- /pz tab: writes what the tab list shows for the Parz users and what the mod makes of it (config/parz-tab.txt), to find out why a custom name is not changed in the tab.

## 1.0.204

### New
- Custom Names: the color code of the selected letter (#RRGGBB) is now a text box, so you can type the code instead of using the wheel.

## 1.0.203

### Fixed
- Custom names in SkyHanni's tab list now have the same colors as in the chat (they were cut down to the 16 Minecraft colors).

## 1.0.202

### Important
- All keys were reset: every old key (the shared one and personal ones) stopped working, so Parz is locked for everybody until they get a new key.
- Get yours in the Parz Discord with the bot command `/newkey`, then enter it in the game with `/pz key <key>` or on the lock screen. You only have to do it once.

## 1.0.201

### New
- Personal keys: every member of the Discord server gets their own key with the new bot command `/newkey` (only you see the answer). Enter it in the game with `/pz key <key>` or on the lock screen; it is saved.
- One key per player: a new `/newkey` makes your old key stop working. The registry only knows a fingerprint of your key, never the key itself.
- A personal key keeps working for 30 days without a connection to the registry. If it is replaced, the mod locks and tells you to get a new one.
- The lock screen and the chat messages now say where to get the key (`/newkey` in the Discord).

## 1.0.200

### Fixed
- Voidgloom Seraph: Clean Beams (`/pz` > Slayers): rebuilt for how the beam phase really works (Broken Heart Radiation, tier IV): 12 beams in 4 groups of 3, stacked 1 block on top of each other, 20 blocks long, the groups at 90° to each other, turning clockwise around the boss.
- The beams are now found by that shape: all four groups point the same way modulo 90°, so they stand out clearly from the other particles around the boss (whatever particle the beams are made of).
- The lines follow the beams while they turn (also smoothly between ticks), with one line per stacked beam, and the particles on the beams are hidden.
- `/pz beams` now shows per boss if the beams are on, their angle, how fast they turn, their heights and which particles were seen around the boss.

## 1.0.199

### Improved
- Voidgloom Seraph: Clean Beams (`/pz` > Slayers): every beam is now one straight, smooth line instead of a row of small squares.

## 1.0.198

### Fixed
- Voidgloom Seraph: Clean Beams (`/pz` > Slayers): the beams are now found only from the dust particles they are made of. The many witch, crit, smoke and flame particles around the boss mixed everything up before, so beams were not found or too short, and other particles were hidden too.
- Only dust particles on a beam are hidden now; everything else around the boss stays as it is.
- `/pz beams` also lists the colors of the dust particles around the boss, to tune the beams further if needed.

## 1.0.197

### Improved
- Voidgloom Seraph: Clean Beams (`/pz` > Slayers): you can now pick the color of the beam lines. Click one of the colors under the setting; green stays the default.

## 1.0.196

### New
- Voidgloom Seraph: Clean Beams (`/pz` > Slayers): in the beam phase every beam is shown as one clean green line from the boss to its end (also through walls) instead of the many swirling particles. Turn it on or off in the Slayers settings.
- The beams are found from the particles around the boss, so it works for every tier; nothing is sent to the server.
- `/pz beams` shows what was found (bosses, beams, particles around the boss) and saves it in `config/parz-beams.txt`, in case a beam is not drawn right.

## 1.0.195

### Improved
- Custom Names (`/pz` > General > Custom Names): over slayer bosses ("Name's SLAYER BOSS") the 's after a custom name now has the color of the last letter of the name instead of its old color. The same in the chat and everywhere else a name is followed by 's.

## 1.0.194

### New
- Copy chat messages (`/pz` > General > Copy Chat Messages): open the chat and right click on a message to copy the whole message, also when it goes over several lines.
- Shift + right click copies the message with its color codes, like `&4` for dark red, `&l` for bold and `&r` for normal (colors that are no Minecraft color as `&#RRGGBB`).
- Names changed by Custom Names are copied as they really are. A short "Copied the message" shows above your hotbar.

## 1.0.193

### Fixed
- Sven Packmaster V Alpha Chief helper (`/pz` > Slayers): it now only follows the boss you spawned, even when another player next to you fights the same boss and reaches the chief phase at the same time.
- Your boss is found by your real account name next to it ("Spawned by: Name" or "Name's SLAYER BOSS"), so it also works when you use a custom name.
- The chiefs of another player's fight are never marked: only the chief under your own boss's name tag (and the soul particles right there) count.
- If several bosses are around and none shows your name yet, nothing is marked instead of the wrong one; as soon as your name shows up the helper switches to your boss.

## 1.0.192

### Improved
- Storage menu (`/storage`, Ender Chest and backpacks): opening an Ender Chest page or a backpack now keeps the whole overview. The open page gets a yellow box and its slots are the real ones, so you can move items in and out right there.
- A click on another page or backpack swaps to it and the overview stays, so you can still see what is in all the other pages. Scroll position and search stay too.
- Your inventory and hotbar are below the overview on the open page as well (clicks, shift-click, double click, the number keys, F and Q work like in the normal menu).
- Search works on the open page too: type in the search box at the top right of the storage window.
- Search matches every word in any order and parts of words (for example "pearl" or "ender pearl"), also on the item type. Matching items get a green frame, the rest is dimmed.

## 1.0.191

### Improved
- Storage: the storage menu, Ender Chest pages and backpacks open in a window of their own, like /pz, so the item list of recipe viewers (REI, EMI, JEI, ...) no longer shows on top of them
- Storage: picking up, putting down, shift-click, double click, number keys, F and Q work in that window like in the normal menu

## 1.0.190

### Fixed
- Slayers: back to the Alpha Chief solver of 1.0.188 (the icon codes added to /pz sven in 1.0.189 are removed again)

## 1.0.189

### Improved
- /pz sven now writes the icons in front of the chief and boss names as codes, so they can be told apart

## 1.0.188

### Improved
- Slayers: the Sven Packmaster V Alpha Chief solver now works like the one of CaribouStonks: it finds your boss and the chiefs the same way, counts the soul particles on the chiefs, and marks the boss itself while it is visible
- /pz sven now also shows the sidebar state, the boss and the evidence of every chief

## 1.0.187

### Improved
- Slayers: the Alpha Chief solver is more tolerant: it also works when the name tags do not carry your name, and it looks further around the name tag
### New
- /pz sven shows what the solver sees (name tags, mobs, why nothing is marked) and saves it to config/parz-sven.txt

## 1.0.186

### New
- Slayers: Sven Packmaster V Alpha Chief solver. The chief your boss is hiding in gets a green box and a line from the middle of your screen, also through walls (switch it on or off under Slayers in /pz)

## 1.0.185

### Improved
- Storage: the empty places in the first row of a page now always have their own colour, also where Hypixel fills them with blank glass panes

## 1.0.184

### Fixed
- Storage: items in your hotbar (and every other slot of a page) can be moved again while an Ender Chest page or backpack is open
- Storage: the inventory strip stays on screen in small windows
- Storage: the inventory below the overview also shows in smaller windows

## 1.0.183

### New
- Storage: your inventory is shown below the storage overview, so you can put a backpack into an empty backpack slot (pick it up and click the slot, or shift-click it)

### Fixed
- Storage: the item on your cursor is shown in the storage overview

## 1.0.182

### Improved
- Faster menus: panels, dividers and gradients are drawn with a few draw calls instead of hundreds, which was costing fps in the storage menu and the other Parz menus
- Faster storage menu: the menu slots are read 10 times a second instead of several times per frame

## 1.0.181

### Fixed
- Storage: Ender Chest pages are numbered by their place in the menu, so the page you have open is no longer shown as a locked page
- Storage: the page buttons list page 1 again, also while you are on another page
- Storage: an open page that is shown as a plain Ender Chest icon is named Ender Chest Page N

## 1.0.180

### Fixed
- Storage: the Ender Chest icon of the menu is no longer counted as a page, so the pages have their right numbers again
- Storage: the page buttons open the page they say

## 1.0.179

### Fixed
- Storage: Ender Chest page 1 is listed again in the page buttons and in the overview
- Storage: the pages after it are numbered correctly again

## 1.0.178

### Fixed
- Storage: the menu headings Ender Chest and Backpacks are no longer counted as pages
- Storage: empty backpack slots are shown as empty and no longer as a backpack you own
- Storage: the page buttons in an opened Ender Chest or backpack only list pages you really have

## 1.0.177

### Improved
- **Storage**: the empty places in the first row of every page and backpack are filled in a lighter purple, so they stand out from the rest.

## 1.0.176

### Fixed
- **Storage page view**: pages and backpacks have different sizes (a backpack can have 1 to 5 rows, Ender Chest pages grow with upgrades). The page now uses its real size, so items in the last row are in the page and no longer shown as buttons below it. Only real buttons (Go Back, Close, page arrows) are shown under the page.
- **Storage page view**: the page buttons at the top are left out when the window is too small to show them with the page and your inventory.

## 1.0.175

### Improved
- **Storage page view**: an open Ender Chest page or Backpack is now shown in the middle of the screen as one page (title, the page with its items, your inventory below) on a darker background. Small number buttons at the top jump to the other pages and backpacks. Moving items, shift-click and the number keys work as before.

## 1.0.174

### Improved
- **New look for `/pz pv`**: the profile viewer now uses the design of the other Parz menus and the website: a dark purple panel with a purple gradient border, purple cards and buttons with pixel borders, square corners.

## 1.0.173

### Improved
- Removed the "Hide Scoreboard" option again.

## 1.0.172

### New
- **Hide Scoreboard**: new option that does not draw the scoreboard (the sidebar of the game), for example if you want to use the scoreboard of another mod. Switch it on in `/pz` > General > Hide Scoreboard (off by default). The scoreboard itself stays, so mods that read it keep working.

## 1.0.171

### New
- **Storage window stays while a page is open**: when you open an Ender Chest page or a Backpack, the storage overview stays on screen. The real slots of that page sit in its tile, your inventory is below, and the other pages are tiles you can click to switch to them. Moving items, shift-click and the number keys work as before.
- The overview remembers the pages and backpacks it has seen, so all of them are there while a page is open.

## 1.0.170

### New
- **Storage overview**: the `/storage` menu now shows all Ender Chest pages and all Backpacks at once, each as a small inventory with its items, in a scrollable window in the design of the Parz website. Click a page to open it, hover an item for its tooltip.
- **Storage search**: click the search box in the storage overview and type to mark matching items in all pages with a gold frame.
- The items of a page are remembered when you open it, so open each page once to fill the overview (switch the whole thing off in `/pz` > General > Custom Storage Menu).

## 1.0.168

### Improved
- **Custom Storage Menu**: the names in the `/storage` overview no longer overlap. The cards are as wide as their names, long names are cut, and the page number shows ("Ender Chest Page 3").
- **Custom Storage Menu**: the inside of an Ender Chest page or a backpack now has the Parz look too (purple panel, a card behind every slot, light title). Slots, items and clicks work exactly as before. Switch it on or off in `/pz` > General > Custom Storage Menu.

## 1.0.167

### Improved
- **New look for every menu**: all Parz menus now use the design of the Parz website: dark purple panels with a purple gradient border, purple cards and buttons and the Minecraft colours. This covers `/pz` (settings), the Dashboard, `/pets`, `/pz custom` (Armor, Item, Name and the pickers) and the key screen.
- The book of `/pz` and `/pets` is now one purple panel with a thin line between the two pages (no more cover, page stack and ribbon).

## 1.0.166

### New
- **Custom Storage Menu**: the `/storage` overview (Ender Chest pages and Backpacks) is now drawn in the design of the Parz website, with a dark purple panel and a purple gradient border. Locked pages are greyed out, hover a page for its tooltip and click it to open it. Switch it on or off in `/pz` > General > Custom Storage Menu.

## 1.0.165

### New
- **FPS Boost** (`/pz` → Performance, off by default): leaves out the SkyBlock clutter that slows the game down and that Sodium or EntityCulling don't recognise. Three parts, each can be switched off on its own:
  - **Hide Damage Numbers**: the damage numbers above mobs are not drawn (hundreds of them in boss fights).
  - **Fewer Particles**: the server's particle spam (explosions, fireworks, hit sparks, smoke, magic, hearts, portals) is dropped. Dust and flames stay, because Hypixel marks things with them.
  - **Hide Far Holograms**: floating name and sign texts farther away than 24 blocks are not drawn.
- Only the drawing is left out, so the boss statistics and all other features keep working.

## 1.0.164

### Improved
- **Boss Fight Statistics**: DMG now also counts your beam and melee hits, not only your abilities.
- Hypixel doesn't say whose damage number is whose, so these hits are an estimate: a number counts as yours when it appears on your line of sight right after your click. Arrows are not counted.
- The chat message at the end of the run shows the exact ability damage and the estimate separately.

## 1.0.163

### New
- **Boss Fight Statistics** (`/pz` → Dungeons): in the boss fight of a dungeon run a "Statistics" box shows your numbers in the boss fight next to the whole run, with the boss share in percent:
  - **DMG**: your ability damage
  - **DEF**: damage you took
  - **HEAL**: health you regained
- The box stays 10 seconds after the boss fight. When the run is over the numbers are written to the chat together with Hypixel's Total Damage and Ally Healing of the run.
- Move and resize the box with `/pz hud`.

## 1.0.162

### Fixed
- **Grand Royal Skin** (Crown of Avarice): the `/pz` custom menu now has all 20 colour versions of the skin instead of only one (Beach is missing: there is no picture of it).
