# Parz

Parz is a client-side [Fabric](https://fabricmc.net/) mod with utilities for **Hypixel SkyBlock**. It adds a book-style
settings menu, a dashboard for your skills and collections, a customised `/pets` menu, a dungeon map and a few
dungeon helpers. It only changes what you see on your own screen: it never sends anything to the server that the
normal game would not send, and it only reads information that the game has already loaded.

## Key

Parz is locked until you enter its key: open `/pz` and paste it, or type `/pz key <key>`. You do this once per
Minecraft instance; the key is saved in `config/parz-key.txt`. While Parz is locked every feature is off, nothing is
sent to the registry or to SkyPrizm (Parz only asks which key is current), and only `/pz key`, `/pz help` and
`/pz update` work.

Only one key works at a time. The owner (the Minecraft account cattgoofy) can replace it in the game with
`/pz newkey`: the new key is shown in the chat, and the old one stops working. The registry only accepts it with Mojang's signatures for that account, so
a custom or faked name is not enough. Without the game it works too: run `new-key.bat` in this folder (or `gradlew newKey` and then
`gradlew build`): it makes a new key, tells the registry and releases a new version. Every Parz asks the registry at the
start and every 5 minutes, so the old key stops working for everybody and the new one has to be entered. The new key is
shown and saved in `parz-key.txt` in your user folder, never in the repository.

## Requirements

| | |
|---|---|
| Minecraft | 26.2 or 26.3 (one jar per version) |
| Fabric Loader | 0.19.0 or newer |
| Fabric API | required |
| Java | 25 or newer |

## Installation

1. Install Fabric Loader and [Fabric API](https://modrinth.com/mod/fabric-api) for your Minecraft version.
2. Download the jar that matches your Minecraft version from the
   [releases page](https://github.com/Kayaniu-xD/parz/releases): `parz-<version>-mc26.2.jar` or
   `parz-<version>-mc26.3.jar`.
3. Put it into your `mods` folder and start the game.

## Updating

Parz updates itself from the GitHub releases.

- When the game starts it checks for a newer version and, if there is one, shows a chat message you can click.
- `/pz update` downloads the newest jar for your Minecraft version and swaps it with the old one in the `mods`
  folder. Restart the game afterwards. If you update again before the restart, only the newest download is
  kept.
- Both the start-up check and the chat message can be turned off in the **Update** category of the menu.

## Commands

| Command | What it does |
|---|---|
| `/pz` | Opens the settings menu |
| `/pz key <key>` | Unlocks the mod with its key |
| `/pz dash` | Opens the dashboard (skills, collections, playtime) |
| `/pz hud` | Opens the HUD editor to move and resize the HUD elements |
| `/pz dungeon` | Prints what the dungeon scanner currently sees (useful for bug reports) |
| `/pz nucleus` | Shows the Nucleus slot machine as a test (`/pz nucleus alloy` for the jackpot) |
| `/pz fishing` | Shows the fishing loot memory as a test (`jawbus`, `thunder` or `ragnarok` to pick one) |
| `/pz customname` | Menu to choose how your name looks to other Parz users (also `/pz customname json <text component>` and `/pz customname reset`) |
| `/pz custom` | Menu with two tabs: **Armor** (head and colors per armor piece; also `/pz custom #RRGGBB` for the pieces you wear and `/pz custom reset` for all pieces) and **Item** (name, model and glint of your items); other Parz users see both |
| `/pz pv` | Profile viewer: your SkyBlock profile, or `/pz pv <name>` for another player |
| `/pz update` | Installs the newest version from GitHub |
| `/pz help` | Lists all commands in the chat with a short description; click a command to run it |

## How it works

### Only on SkyBlock
By default every Parz feature is only active while you are on Hypixel SkyBlock (setting **Only on SkyBlock**).

### Settings menu (`/pz`)
The settings are shown as an open book. The categories are on the left, the options of the selected category on the
right. All settings are saved in `config/parz.json`.

The glass pane in the top left corner of the `/skyblockmenu` can be replaced by a button that opens this menu
(setting **SkyBlock Menu Button**).

### Dashboard and HUD trackers (`/pz dash`, `/pz hud`)
The dashboard lists your SkyBlock skills and collections as cards. The data comes from the menus of the game:
open `/skills` and `/collections` once and Parz reads them. Opening `/pz dash` also loads your skills, collections and
boss collections from [SkyPrizm](https://skyprizm.com/), so they are there without opening those menus (SkyPrizm gets
your Minecraft name; the setting **Load from SkyPrizm** turns this off). What the game showed more recently is kept.
Afterwards:

- **Live collections**: collections go up while you play. Parz counts items you pick up and items that go into
  your sacks (read from the `[Sacks]` chat message). Enchanted items count as the items they are made of.
- **Subtract lost items**: a collection goes down again when items disappear from your inventory or sacks.
  Items sold to the Bazaar or an NPC, and items used in menus, are not subtracted.
- **Boss collections** also go up when a dungeon run ends, based on the completion message in the chat
  (for example `Master Mode - M7` followed by `Defeated ... in ...`). A boss collection only counts up once you have
  opened it in `/collections` at least once.
- **Skill XP per hour** is calculated from the XP you gain while you play.
- **Playtime** per world is tracked as well.

Click a card to pin it. Pinned skills and collections are drawn on your screen as HUD trackers. `/pz hud` opens the
editor: drag an element to move it, use the mouse wheel to resize it. A grid helps you to line things up; elements
snap to the grid, to the screen edges and to the screen center, and a cyan line shows what they are aligned to.

Dashboard data is saved in `config/parz-dashboard.json`. If you start the game with another Minecraft account, the
data of the previous account is removed.

### Profile viewer (`/pz pv`)
A window with the main tabs of [SkyPrizm](https://skyprizm.com/), filled with the data of that website (used with the
permission of its owner), in the look of a contest tracker: a see-through black box with orange headings and bright
values. `/pz pv` shows your own profile, `/pz pv <name>` the one of another player; the box at the
top right looks up the next name. Click **Profile** under the name to switch between SkyBlock profiles.

- **Overview**: player model (turn it with the mouse), rank, SkyBlock level, net worth, game stage, magical power,
  Catacombs level, skill average, secrets, age of the profile and social links.
- **Analysis**: the Profile Analysis of the website: overall completion, game stage and reference, and the completion of
  all 24 areas (Skills, Slayers, Slaying Tasks, Dungeons, Pets, Accessories, Powers, Mining, Foraging, Farming, Rift,
  Crimson Isle, Museum, Bestiary, Collections, Minions, Essence Shop, Fishing, Event Tasks, Harp Songs, Abiphone
  Contacts, Consumable Items, Objectives and General Tasks) with a spider chart, weighted with the rules of the
  website. Click an area, in the lists or on the chart, to see what is still missing in it: every minion, collection,
  museum item, mob family, song, objective and so on. **Show all** adds what is done.
- **Skills**: every skill with its level, XP and progress, and the skill average.
- **Inventory**: inventory, armor, equipment, wardrobe, ender chest, backpacks, accessory bag, vault and bags, with the
  items and tooltips as in the game, and a search over everything.
- **Pets**: the active pet, the pet collection, levels, held items and skins, and the missing pets sorted by what they
  cost in their highest rarity (the cheapest first, those that are not sold at the end).
- **Slayers**: level and XP of every slayer and the bosses killed per tier.
- **Dungeons**: Catacombs and class levels, and for every floor and Master Mode floor the runs, best score and
  personal best.

- **Combat**: combat skill, slayer XP, bestiary, mythological kills, reputation, kills, deaths, highest damage and
  what the player killed and died to most.
- **Mining** and **Foraging**: powders, whispers, perks and gifts, and the Heart of the Mountain and Heart of the Forest
  as skill trees, for each of the five saved setups. The whispers show what is left and what the shown setup has spent.
- **Talismans**: magical power, the accessory bag by rarity, possible upgrades and missing accessories (the cheapest
  first, with their price; those that are not sold at the end).
- **Attributes**: every attribute with its tier and shards, per rarity. Click one to search the Bazaar for its shard
  (`/bz`, which needs a Booster Cookie).
- **Compare**: type another name to see both profiles side by side (overview, skills, slayers and every area of the
  analysis), the better value highlighted.
- **Upgrades**: what can still be bought for SkyBlock XP, with its coins and the coins per XP: pets, accessories,
  power stones, attributes, fish family, minions, museum, bank, Abiphone, exportable crops, garden plots, composter,
  taming cap, fast travel, consumables and the essence shop. Pick a target level and it works out the cheapest way
  there with the current prices of SkyPrizm.

A lookup sends the name of the player you asked for to skyprizm.com; nothing is sent unless you use the command or open `/pz dash`
(see above). Pet names, textures and levels come from the item repository of
NotEnoughUpdates (MIT license).

### Look of the menus
All menus of Parz (`/pz`, Dashboard, `/pets`, `/pz custom`, key screen, `/storage`) use the design of the Parz website: dark purple tooltip panels with a purple gradient border, purple cards and the Minecraft colours.

### Custom storage menu (`/storage`)
The storage is one overview of everything, in the design of the Parz website (it can be switched off in the settings, `/pz` > General > Custom Storage Menu). Idea: the storage overlay of Skysoft, written from scratch.

- Every Ender Chest page and every Backpack is a small inventory with its items, in a scrollable window. Locked pages are greyed out.
- The items of a page are remembered the last time you had the page open (the server only sends them then) and are saved in the config folder (`parz-storage-cache.json`). A page you have not opened yet says so.
- Click a page to open it. An open page is shown in the middle of the screen on a darkened game: its items as one tile with the real slots (moving items, shift-click and the hotbar keys work as always), your inventory below, and small number buttons to jump to the other pages and backpacks (`/enderchest N`, `/backpack N`).
- Click the search box and type: matching items in all pages get a gold frame, the rest is dimmed. Esc closes the menu as usual.
- Hover an item for its normal tooltip, scroll with the mouse wheel.

### Custom pets menu (`/pets`)
The vanilla `/pets` chest menu is shown as a book (it can be switched off in the settings):

- Pet list on the left with the level, name, favourite star and a green gem for the active pet.
- Details of the selected pet on the right (its normal tooltip) and the buttons of the original menu, sorted into
  groups: pet actions (Despawn, Convert to item, Exp Sharing), navigation (Previous / Next Page, Go Back, Close,
  Search, Sort) and the rest (Pet Slots, Autopet, Pet Score Rewards, Pet Visibility). Every button stays at its own spot.
- One click selects a pet, a double click summons or despawns it.
- **Right click** on a pet makes it a favourite (or removes the star). Parz reads the click the server wants for
  that from the tooltip of the pet.
- Favourite pets are listed first. The equipped pet is shown on the first page, at the top, under the heading
  **Equipped Pet**, even if it is on another page. A pet from another page can only be looked at there; to despawn
  it, open its page.
- **Pet Collection**: a second view that lists every pet of the game with the highest rarity it can have. Pets you
  own show the best rarity you have; missing pets are shown as grey dye. It can be filtered (all / missing / not at
  max rarity) and sorted by rarity. Parz learns your pets from every page of the menu you open, so open each page
  once. Pets you sell disappear from the list again when the page is read next time.

### Dungeons
- **Dungeon Map**: shows every room of the dungeon on your screen from the very start, also rooms you have not
  entered. The map is not read from the Magic Map item in your hotbar: Parz scans the blocks that are already loaded
  in your game and recognises each room by its blocks. The entrance is always at the bottom. Rooms show their name
  and the number of secrets, and their state (not entered / entered / cleared / completed / failed). A footer shows
  score, secrets, crypts and deaths. Move and resize the map with `/pz hud`. In the boss room the map is hidden.
- **Boss Fight Statistics**: in the boss fight of a dungeon run, a "Statistics" box shows your numbers in the boss
  fight next to the same numbers for the whole run, with the boss share in percent: DMG = your damage, DEF = damage
  you took, HEAL = health you regained (both read from the health on your action bar). DMG is your ability damage
  exactly (the "Your ... hit ... enemies for ... damage" messages) plus your beam and melee hits as an estimate:
  Hypixel does not say whose damage number is whose, so a number counts as yours if it appears on your line of sight
  about one ping after your left click, one per mob and click. In a boss fight a teammate's number on the same boss
  can be taken for yours. Arrows are not counted. The chat message shows both parts separately. The box stays 10 seconds after the boss fight; when the run is over the numbers are written to the
  chat together with Hypixel's own Total Damage and Ally Healing of the run (Hypixel caps Total Damage at
  2,147,483,647). Move and resize the box with `/pz hud`.
- **M7 Dragon Arrow Stack**: in the dragon phase of the Master Mode 7 boss fight, a cyan ring appears while a dragon
  is spawning. It shows where to aim your bow so that the arrow lands on the stack position of that dragon, with the
  drop of the arrow included. The ring always faces you, is visible through walls and gets bigger with the distance.
  Once started it stays on for the whole dragon phase, until you leave the dungeon (the sidebar stops showing the
  dungeon during the Wither King fight; that does not switch it off).
  The positions and the calculation are the ones of the Wither Dragons feature of
  [NoammAddons](https://github.com/Noamm9/NoammAddons).

### Performance
- **FPS Boost** (off by default): leaves out the SkyBlock clutter that general performance mods (Sodium,
  EntityCulling, ...) can't recognise. Three parts, each can be switched off on its own:
  - **Hide Damage Numbers**: the damage numbers above mobs are not drawn.
  - **Fewer Particles**: the particle spam of the server (explosions, fireworks, hit sparks, smoke, magic, hearts,
    portals) is dropped. Dust and flames stay, since Hypixel marks things with them (the M7 dragon arrow stack still
    gets its spawn particles).
  - **Hide Far Holograms**: floating hologram text farther away than 24 blocks is not drawn.

  Only the drawing is left out: the game still knows these things, so the boss statistics keep counting.

### Crystal Hollows
- **Nucleus Slot Machine**: when you place all crystals and the loot bundle of the Crystal Nucleus appears in the
  chat, a slot machine with three reels spins on your screen and stops on the rarest item you got (rated with the loot
  table of the SkyBlock wiki). If you got a Divan's Alloy, all three reels stop on the alloy, like three sevens.
  Try it with `/pz nucleus` or `/pz nucleus alloy`.

### Fishing
- **Loot Memory**: when Lord Jawbus, Thunder or Ragnarok is dead, a memory board with all the loot it can drop
  appears on your screen, all cards face up. Then every card of an item you did **not** get is turned around; the
  cards of your drops stay open and glow. Parz knows the creature from its spawn message, sees it die when its name
  tag disappears, and reads your drops from the "DROP!" chat lines and from the items that arrive in your
  inventory. Try it with `/pz fishing`.

- **Trophy Froggs**: on the Lotus Atoll, while you hold a water fishing rod, a list of all twelve trophy frogs sorted by
  rarity, with how many you caught and a check mark or a red cross for bronze, silver, gold and diamond. Open the menu
  of **Researcher Ribery** once and Parz reads what you already have (until then unknown tiers show a ?). Every catch
  after that is counted from the "TROPHY FROG!" chat message. The list has no background. With the setting **Hide
  Completed Frogs** a frog disappears from it once you have all four of its trophies. Move and resize the list with `/pz hud`. The numbers are
  saved per Minecraft account in `config/parz-frogs.json`; after switching your SkyBlock profile, open Ribery's menu
  again.

### Other
- **Badge / name**: every player who uses Parz is shown as `[ዞ] Name` (red brackets and name, gold symbol) in the tab
  list, in the scoreboard (for example the party list in a dungeon), in the chat, above the head and in the "Spawned by: Name" line above a slayer boss, so you can see who else has
  the mod. The setting **Custom Names** (`/pz`, General; on by default) switches this off completely on your screen: no name
  is changed, neither yours nor those of others (chat lines that are already there keep their look; others still see your custom name).
  In the tab list and the scoreboard only the drawing is changed: other mods (dungeon maps, for example) still read the
  real names. This covers the tab list and sidebar of the game and the compact tab list of SkyHanni; a mod that draws
  its own scoreboard or tab list from those names shows the real ones.
  With `/pz customname` everybody chooses their own look:
  one text (`{name}` = the real name) with one color for everything or a color for every single letter, or a Minecraft
  text component in JSON (the menu can write the JSON from your letters). The "Presets" button opens a list where you save a look under a name and load it again (saved in `config/parz-badge-presets.json`) (`{name}` stands for the
  real name; at most 48 characters and 16 colored pieces; clicks and hover texts are removed). It is saved in
  `config/parz-badge.json` and stays until you change or reset it. To know who uses Parz and how they want to look, the mod reports your Minecraft **name and
  UUID** and the chosen name format to a small registry (see [server/](server/)) while you are in a world and reads
  the list of the others; nothing else is sent (no IP address is stored, no server, no chat). Entries disappear 7
  minutes after the last report. If the registry is not reachable, only your own account (and `cattgoofy`) get the badge.
- **Custom armor** (`/pz custom`, tab **Armor**): every choice belongs to **one armor piece**, the one you wear in that
  slot (recognised by the own ID of the SkyBlock item). It shows while you wear that piece; other armor looks normal,
  so every set can have its own colors. The menu has a preview of your player. Pick a slot under the preview and click
  what you want. **Helmet**: any SkyBlock item that is a head (armor heads, minions of every tier, and so on) or skin
  (helmet skins like Celestial Goldor, pet skins and their variants) is shown instead of your helmet; animated skins
  move, for everybody with Parz. Right-click an animated skin (like the Awakened Wither Helmet Skin (Necron)) to see
  its pictures one by one: each one from the second on can be chosen as a skin that stands still (the first one stands
  for the whole animation). This works in the head list of the **Item** tab too. The items come from the public Hypixel items API and are saved in
  `config/parz-heads.json`; the skins are part of Parz and come from the public SkyBlock item repository, so new ones
  arrive with a Parz update. The list can be searched by name. **Chestplate, leggings and boots**: a color, from the palette or typed as `#RRGGBB` in
  the search box (the piece is drawn as leather armor in that color, whatever armor you really wear, SkyBlock armor included).
  The menu lists the dyes of SkyBlock under their real names (Carmine Dye, Necron Dye, Pure White Dye, ...; 42 normal dyes, list of
  the SkyBlock wiki), drawn as the dye items of the game (heads with the texture of the dye). The first entries are the **animated dyes** (Aurora, Rose, Portal, Lucky, ... 27 of them): the piece changes its
  color the way the dye does, for everybody with Parz (the colors are the frames of the public SkyBlock item repository, 20 per second). "Same color on worn pieces" copies the
  color of the selected slot to the other two. Your choice is saved at once in `config/parz-armor.json` and sent to
  the registry, so every Parz user sees it within a minute or two, and it is still there the next time you start the
  game. The registry only stores the texture of the head and the colors. The custom head only replaces a helmet slot
  that is not empty, and your chosen colors win over the dye the armor already has. It also works when the Catharsis mod draws custom SkyBlock armor models: for the slots you chose
  something for, Parz switches those custom models off so your head and colors show instead. A color chosen in Parz
  also wins over a dye you set for the piece in Skyblocker.
- **Custom items** (`/pz custom`, tab **Item**; like the item customization of Skyblocker): **Select Item** picks an
  item of your inventory (only SkyBlock items with an own ID: weapons, tools, armor, accessories). **Glint** switches the
  enchantment glint (Default / On / Off). **Select Model** shows every item model of the game and your resource packs
  and every SkyBlock head; a model id can also be typed into **Item Model Override**. The name editor changes the
  name: bold, italic, underline, strikethrough and obfuscated, the 16 Minecraft colors, any color (**Custom**) and
  gradients; it works on the marked letters, or on the whole name if nothing is marked. An empty name field gives the
  item its normal name back, **Reset item** removes everything. The changes belong to exactly that item, are saved in
  `config/parz-items.json` and show in tooltips, the name above the hotbar, menus and the hand. The real item is not
  changed.
- **Shared looks**: your item looks (Item tab) and armor piece looks (Armor tab) are shown to **other Parz users**
  too: on the item in your hand, on the armor you wear, in server menus and in the profile viewer of BetterPV
  (`/pv`: player model, armor sets, item icons and names). For this Parz sends the chosen name, model, glint, head and
  color together with the item's own SkyBlock ID (and its kind) to the registry, which keeps them for 30 days after
  they were last sent, so they also show while you are offline. Removing all your looks deletes them there. A custom
  look takes the place of the look of the official Hypixel resource pack.
- **Window title** (General settings **Vanilla Window Title** / **Fabric Window Title**): some clients rename the game
  window (for example to "Nebula Client 2.5.10"). Parz forces the title Minecraft itself would use. **Fabric Window
  Title** is on by default and gives the title of a modded game (`Minecraft* 26.2`, the star is added when mods like
  Fabric are installed); turn on **Vanilla Window Title** instead for the plain one (`Minecraft 26.2`). Only one can be
  on; with both off the title is not touched. The part after the version (Singleplayer, Multiplayer, ...) is kept. Parz
  builds the title itself like Minecraft does and puts it on the window several times per second, so it also wins
  against a client that renames the window behind Minecraft's back or replaces Minecraft's own title code.
- **Remove Damage Shake** removes the screen shaking (the camera tilt) when you take damage. The red flash stays.
- **Remove Blindness** hides the black fog of the blindness effect. The effect itself stays, so you still can not
  sprint.

## Credits and licenses

- [SkyPrizm](https://skyprizm.com/): the profile viewer (`/pz pv`) is modeled on this website and shows its data, with
  the permission of its owner.
- The pet data of the profile viewer comes from the item repository of
  [NotEnoughUpdates](https://github.com/NotEnoughUpdates/NotEnoughUpdates-REPO) (MIT license, included in the jar).
- The list of pets comes from the [Hypixel SkyBlock wiki](https://hypixel-skyblock.fandom.com/).
- The skins and their pictures come from the item repository of
  [NotEnoughUpdates](https://github.com/NotEnoughUpdates/NotEnoughUpdates-REPO) (MIT license, included in the jar).
- Parz is not affiliated with Hypixel or Mojang.

Parz itself is not released under an open source license (all rights reserved).
