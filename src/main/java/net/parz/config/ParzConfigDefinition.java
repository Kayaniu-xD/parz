package net.parz.config;

import net.parz.config.ConfigModel.Category;
import net.parz.config.ConfigModel.Toggle;

import java.util.ArrayList;
import java.util.List;

/**
 * The categories and options shown in the /pz menu.
 */
public final class ParzConfigDefinition {
	public static final List<Category> CATEGORIES = new ArrayList<>();

	// ---- General ---------------------------------------------------------------
	public static final Category GENERAL = category("General", "General features.");

	public static final Toggle ONLY_SKYBLOCK = GENERAL.toggle(
			"general.only_skyblock",
			"Nur auf SkyBlock",
			"Alle Funktionen von Parz sind nur aktiv, wenn du auf Hypixel SkyBlock bist.",
			true);

	public static final Toggle REMOVE_BLINDNESS = GENERAL.toggle(
			"general.remove_blindness",
			"Remove Blindness",
			"Removes the visual blindness effect (black fog). The effect itself stays, so you still cannot sprint.",
			false);

	public static final Toggle MENU_BUTTON = GENERAL.toggle(
			"general.menu_button",
			"SkyBlock Menu Button",
			"Replaces the top left glass pane of the /skyblockmenu with a button that opens the Parz menu.",
			true);

	public static final Toggle PETS_MENU = GENERAL.toggle(
			"general.pets_menu",
			"Custom Pets Menu",
			"Shows the /pets menu in the Parz book design: pet list on the left, details and buttons on the right.",
			true);

	public static final Toggle STORAGE_MENU = GENERAL.toggle(
			"general.storage_menu",
			"Custom Storage Menu",
			"Shows the /storage menu (Ender Chest pages and Backpacks) in the design of the Parz website: dark purple panel with a purple border. Off: the normal menu.",
			true);

	public static final Toggle NO_HURT_SHAKE = GENERAL.toggle(
			"general.no_hurt_shake",
			"Remove Damage Shake",
			"Removes the screen shaking (the camera tilt) when you take damage. The red flash stays, so you still see that you were hit.",
			false);

	public static final Toggle TITLE_VANILLA = GENERAL.toggle(
			"general.title_vanilla",
			"Vanilla Window Title",
			"Forces the title of the game window to the vanilla one (\"Minecraft 26.2\"), also when another mod or client renames the window. Only one of the two window title settings can be on.",
			false);

	public static final Toggle TITLE_FABRIC = GENERAL.toggle(
			"general.title_fabric",
			"Fabric Window Title",
			"Forces the title of the game window to the one of a modded game (\"Minecraft* 26.2\", the star marks mods like Fabric), also when another mod or client renames the window. On by default. Only one of the two window title settings can be on.",
			true);

	static {
		TITLE_VANILLA.exclusiveWith = TITLE_FABRIC;
		TITLE_FABRIC.exclusiveWith = TITLE_VANILLA;
	}

	public static final Toggle MOB_NAMES = GENERAL.toggle(
			"general.mob_names",
			"Mob Names",
			"Your own names for mobs, like the Diana mobs: /pz mobname add Minos Inquisitor = Mini replaces the words in the name tag over the mob (health and level stay). &c style color codes work in the new name. Only on your screen.",
			true);

	public static final Toggle CUSTOM_NAMES = GENERAL.toggle(
			"general.custom_names",
			"Custom Names",
			"Shows the custom names of Parz users (like [ዞ] Name), yours and those of others: in the tab list, scoreboard, chat, above heads and over slayer bosses. Off: every name looks normal on your screen.",
			true);

	public static final Toggle CHAT_COPY = GENERAL.toggle(
			"general.chat_copy",
			"Copy Chat Messages",
			"In the open chat: right click on a message copies the whole message, shift + right click copies it with its color codes (&c red, &l bold, &r normal ...).",
			true);

	// ---- Dashboard & HUD ---------------------------------------------------------
	public static final Category DASHBOARD = category("Dashboard", "SkyBlock dashboard (/pz dash) and HUD trackers (/pz hud).");

	public static final Toggle PROFILE_DATA = DASHBOARD.toggle(
			"dashboard.profile_data",
			"Load from SkyPrizm",
			"When you open /pz dash, your skills and collections are loaded from skyprizm.com (it gets your Minecraft name), so you don't have to open the menus of the game first.",
			true);

	public static final Toggle SKILL_XP_PER_HOUR = DASHBOARD.toggle(
			"dashboard.skill_xp_per_hour",
			"Skill XP per Hour",
			"Shows how much skill XP you gain per hour in the dashboard and in the HUD.",
			true);

	public static final Toggle HUD_TRACKERS = DASHBOARD.toggle(
			"dashboard.hud_trackers",
			"HUD Trackers",
			"Shows the skills and collections you pinned in /pz dash on your screen. Move them with /pz hud.",
			true);

	public static final Toggle LIVE_COLLECTIONS = DASHBOARD.toggle(
			"dashboard.live_collections",
			"Live Collections",
			"Raises your collections while you play: items you pick up and items that go into your sacks (read from the [Sacks] chat message). Enchanted items count as what they are made of.",
			true);

	public static final Toggle SUBTRACT_COLLECTIONS = DASHBOARD.toggle(
			"dashboard.subtract_collections",
			"Subtract Lost Items",
			"Lowers a collection again when items disappear from your inventory or sacks. Items sold to the Bazaar or an NPC and items used in menus are not subtracted.",
			true);

	// ---- Dungeons --------------------------------------------------------------------
	public static final Category DUNGEONS = category("Dungeons", "Dungeon tools for The Catacombs.");

	public static final Toggle DUNGEON_MAP = DUNGEONS.toggle(
			"dungeons.map",
			"Dungeon Map",
			"Shows every room of the dungeon on your screen from the start, found by reading the blocks that are already loaded in your game (nothing is sent to the server). The entrance is always at the bottom. Move and resize it with /pz hud.",
			true);

	public static final Toggle DUNGEON_MAP_NAMES = DUNGEONS.toggle(
			"dungeons.map_names",
			"Room Names",
			"Writes the name and the number of secrets on every room. Rooms that are not recognised show their type or a ?.",
			true);

	public static final Toggle DUNGEON_MAP_STATUS = DUNGEONS.toggle(
			"dungeons.map_status",
			"Room Status",
			"Rooms you have not entered are darker. A white check mark = cleared, green = completed, red cross = failed (read from the Magic Map if you carry it).",
			true);

	public static final Toggle BOSS_STATS = DUNGEONS.toggle(
			"dungeons.boss_stats",
			"Boss Fight Statistics",
			"In the boss fight of a dungeon run a box shows your numbers in the boss fight next to the whole run: DMG = your damage: abilities exactly (the \"Your ... hit ... for ... damage\" messages) plus your beam and melee hits as an estimate (damage numbers on your line of sight right after your click; teammates' hits on the same boss can slip in). Arrows are not counted, DEF = damage taken, HEAL = health regained. When the run is over they are written to the chat, with Hypixel's Total Damage and Ally Healing of the run. Move and resize the box with /pz hud.",
			true);

	public static final Toggle DRAGON_CIRCLES = DUNGEONS.toggle(
			"dungeons.dragon_circles",
			"M7 Dragon Arrow Stack",
			"Only in the Master Mode 7 boss fight (dragon phase): while a dragon spawns, a cyan ring shows where to aim your bow for the arrow stack (the arrow drop is included). Same positions and calculation as the Wither Dragons feature of NoammAddons.",
			true);

	// ---- Slayers -------------------------------------------------------------------------
	public static final Category SLAYERS = category("Slayers", "Tools for the slayer bosses.");

	public static final Toggle SVEN_CHIEF = SLAYERS.toggle(
			"slayers.sven_chief",
			"Sven Packmaster V: Alpha Chief",
			"In the Sven Packmaster tier V fight the boss hides in one of the four chiefs (Warrior, Ranger, Howling, Explosive Wolf); only its name tag shows which. The chief with your boss inside is marked with a green box and a line from the middle of your screen, also through walls. Only your own fight is marked. Read from the mobs and name tags around you; nothing is sent to the server.",
			true);

	public static final Toggle VOIDGLOOM_BEAMS = SLAYERS.toggle(
			"slayers.voidgloom_beams",
			"Voidgloom Seraph: Clean Beams",
			"In the beam phase of the Voidgloom Seraph (Enderman slayer) every beam is shown as one clean line from the boss to its end, also through walls, instead of the many particles. Pick the color of the line below. Found by reading the particles around the boss; nothing is sent to the server. /pz beams shows what was found.",
			true).withColor("slayers.voidgloom_beams.color", 0x55FF55);

	// ---- Performance ---------------------------------------------------------------------
	public static final Category PERFORMANCE = category("Performance", "Makes the game run smoother.");

	public static final Toggle FPS_BOOST = PERFORMANCE.toggle(
			"performance.fps_boost",
			"FPS Boost",
			"Leaves out what SkyBlock sends in masses and slows the game down: switch the parts below on or off. Only the drawing is left out, so the boss statistics and the other features keep working. Sodium, EntityCulling and the like can't do this: they don't know what is clutter on SkyBlock.",
			false);

	public static final Toggle FPS_DAMAGE_NUMBERS = PERFORMANCE.toggle(
			"performance.damage_numbers",
			"Hide Damage Numbers",
			"Part of FPS Boost: the damage numbers above mobs are not drawn. In dungeon boss fights these are hundreds of floating texts.",
			true);

	public static final Toggle FPS_PARTICLES = PERFORMANCE.toggle(
			"performance.particles",
			"Fewer Particles",
			"Part of FPS Boost: hides the particle spam of the server (explosions, fireworks, hit sparks, smoke, magic, hearts, portals). Dust and flames stay, because Hypixel marks things with them (the M7 dragon spawns, for example).",
			true);

	public static final Toggle FPS_FAR_HOLOGRAMS = PERFORMANCE.toggle(
			"performance.far_holograms",
			"Hide Far Holograms",
			"Part of FPS Boost: floating hologram text (names over NPCs and mobs, signs of the hubs) farther away than 24 blocks is not drawn.",
			true);

	// ---- Crystal Hollows -----------------------------------------------------------------
	public static final Category HOLLOWS = category("Crystal Hollows", "Tools for the Crystal Hollows.");

	public static final Toggle NUCLEUS_SLOT = HOLLOWS.toggle(
			"hollows.nucleus_slot",
			"Nucleus Slot Machine",
			"When you place all crystals and get the loot bundle of the Crystal Nucleus, a slot machine spins on your screen and stops on the rarest item you got. With a Divan's Alloy all three reels show the alloy: jackpot. Try it with /pz nucleus.",
			true);

	// ---- Fishing -------------------------------------------------------------------------
	public static final Category FISHING = category("Fishing", "Tools for fishing.");

	public static final Toggle FISHING_PUZZLE = FISHING.toggle(
			"fishing.puzzle",
			"Loot Memory",
			"When Lord Jawbus, Thunder or Ragnarok is dead, a memory board shows all the loot it can drop. The cards of everything you did not get are turned around, your drops stay open. Try it with /pz fishing.",
			true);

	public static final Toggle TROPHY_FROGS = FISHING.toggle(
			"fishing.trophy_frogs",
			"Trophy Froggs",
			"On the Lotus Atoll, while you hold a water fishing rod: a list of all trophy frogs with the tiers (bronze, silver, gold, diamond) you have and are missing. Open the menu of Researcher Ribery once to read your numbers; new catches are counted from the chat. Move it with /pz hud.",
			true);

	public static final Toggle TROPHY_FROGS_HIDE_COMPLETE = FISHING.toggle(
			"fishing.trophy_frogs_hide_complete",
			"Hide Completed Frogs",
			"Trophy Froggs only lists the frogs you still need: a frog disappears once you have its bronze, silver, gold and diamond trophy.",
			false);

	// ---- Update --------------------------------------------------------------------
	public static final Category UPDATE = updateCategory("Update", "Check for a new Parz version and install it from GitHub.");

	public static final Toggle UPDATE_CHECK = UPDATE.toggle(
			"update.check_on_start",
			"Check on Start",
			"Looks for a new Parz version on GitHub every time the game starts.",
			true).evenLocked();

	public static final Toggle UPDATE_CHAT = UPDATE.toggle(
			"update.chat_message",
			"Chat Message",
			"Shows a message in the chat (with a click to update) when a new version is available.",
			true).evenLocked();

	private ParzConfigDefinition() {
	}

	private static Category updateCategory(String name, String description) {
		Category category = category(name, description);
		category.updatePage = true;
		return category;
	}

	private static Category category(String name, String description) {
		Category category = new Category(name, description, null);
		CATEGORIES.add(category);
		return category;
	}
}
