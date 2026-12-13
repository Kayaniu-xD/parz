package net.parz.badge;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.parz.Debug;
import net.parz.config.ParzConfigDefinition;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The name of every Parz user as that player chose it (default "[ዞ] Name"), in the tab list, the scoreboard, the
 * chat and above the head. It only changes how the name is drawn on your own screen and can be switched off
 * completely (setting "Custom Names" in General): then no name is changed, neither yours nor those of others.
 *
 * <p>The tab list and the scoreboard of the game keep the real names; only what is drawn is changed. Other mods
 * read those names to find players (dungeon maps, SkyHanni) and break if they see custom ones.
 */
public final class PlayerBadge {
	/** The symbol of the default look (it is drawn as the H badge). */
	private static final String SYMBOL = "ዞ";

	private PlayerBadge() {
	}

	/** False while the setting "Custom Names" is off. */
	public static boolean enabled() {
		return ParzConfigDefinition.CUSTOM_NAMES.isEnabled();
	}

	/** The name in the format its player chose (default: "[ዞ] Name"). */
	private static MutableComponent badgeAndName(String playerName, boolean legacyColors) {
		return BadgeFormat.render(ModUsers.formatOf(playerName), playerName, legacyColors);
	}

	/** The name as "[ዞ] Name" if it is a badge account (by its profile name), otherwise unchanged. */
	public static Component apply(String playerName, Component original) {
		return apply(playerName, original, false);
	}

	/** legacyColors: only the 16 Minecraft colors (for the tab list, see BadgeFormat.render). */
	public static Component apply(String playerName, Component original, boolean legacyColors) {
		if (original == null || playerName == null || !enabled() || !ModUsers.isUser(playerName)) {
			return original;
		}
		if (original.getString().contains(SYMBOL)) {
			return original; // already there
		}
		return badgeAndName(playerName, legacyColors);
	}

	/**
	 * For lists whose entries are not the real profiles: the SkyBlock tab list shows "[550] Pay2Loze" in entries
	 * with made-up profile names, so the name is looked for in the TEXT. The badge goes in the place of the name,
	 * everything else of the line (the level, the icons) stays as it is.
	 */
	public static Component applyInText(Component original) {
		return replaceNames(original, 1, true);
	}

	/** A chat message: every name of a Parz user in it is replaced (the message itself is not touched for other mods). */
	public static Component applyInChat(Component original) {
		if (original == null) {
			return null;
		}
		String text = original.getString();
		if (text.startsWith("[Parz]") || Debug.isOwnMessage(text)) {
			return original;
		}
		return replaceNames(original, 8, false);
	}

	/**
	 * The name tag of a slayer boss: Hypixel writes "Name's SLAYER BOSS" (older: "Spawned by: Name") over the boss for the player
	 * who spawned it. Only that line is changed (other custom names are left alone).
	 */
	public static Component applyInSlayerTag(Component original) {
		if (original == null) {
			return null;
		}
		String text = original.getString();
		if (!text.contains("SLAYER BOSS") && !text.contains("Spawned by")) {
			return original;
		}
		return replaceNames(original, 1, false);
	}

	/**
	 * A name tag over an entity (a player, or an armor stand with a name like a dead teammate in a dungeon): the name of a
	 * Parz user in it is replaced and everything else of the tag (a level, a score, an icon) stays.
	 */
	public static Component applyInEntityName(Component original) {
		if (original == null) {
			return null;
		}
		return replaceNames(original, 1, false);
	}

	private record Match(int start, int end, String name) {
	}

	/** Replaces up to maxMatches names of Parz users in the text by their chosen format. */
	private static Component replaceNames(Component original, int maxMatches, boolean legacyColors) {
		if (original == null) {
			return null;
		}
		String text = original.getString();
		if (!enabled() || text.isEmpty() || text.contains(SYMBOL)) {
			return original;
		}
		String lower = text.toLowerCase(Locale.ROOT);
		List<Match> found = new ArrayList<>();
		for (String candidate : ModUsers.names()) {
			int from = 0;
			while (true) {
				int index = lower.indexOf(candidate, from);
				if (index < 0) {
					break;
				}
				int after = index + candidate.length();
				// "§6Pay2Loze": mods that reformat the chat write the old color codes into the text, and the code letter
				// right before the name must not count as part of it
				boolean afterColorCode = index >= 2 && lower.charAt(index - 2) == '§';
				boolean wordStart = index == 0 || afterColorCode || !isNameChar(lower.charAt(index - 1));
				boolean wordEnd = after >= lower.length() || !isNameChar(lower.charAt(after));
				if (wordStart && wordEnd) {
					found.add(new Match(index, after, text.substring(index, after)));
				}
				from = index + 1;
			}
		}
		if (found.isEmpty()) {
			return original;
		}
		found.sort(Comparator.comparingInt(Match::start));
		List<Match> matches = new ArrayList<>();
		int lastEnd = -1;
		for (Match match : found) {
			if (match.start() >= lastEnd && matches.size() < maxMatches) {
				matches.add(match);
				lastEnd = match.end();
			}
		}

		// "Name's SLAYER BOSS": the 's right after a name gets the color of the last letter of the custom name
		List<int[]> suffixes = new ArrayList<>(); // start, end, rgb
		for (Match match : matches) {
			int end = match.end();
			if (end + 2 <= text.length() && (text.charAt(end) == '\'' || text.charAt(end) == '\u2019')
					&& Character.toLowerCase(text.charAt(end + 1)) == 's'
					&& (end + 2 == text.length() || !isNameChar(text.charAt(end + 2)))) {
				TextColor color = lastColor(badgeAndName(match.name(), legacyColors));
				if (color != null) {
					suffixes.add(new int[]{end, end + 2, color.getValue()});
				}
			}
		}

		// the line piece by piece (every piece has its own style): cut it at the names
		List<String> texts = new ArrayList<>();
		List<Style> styles = new ArrayList<>();
		original.visit((style, piece) -> {
			texts.add(piece);
			styles.add(style);
			return Optional.empty();
		}, Style.EMPTY);
		MutableComponent result = Component.literal("");
		int offset = 0;
		int mi = 0;
		boolean inserted = false;
		for (int i = 0; i < texts.size(); i++) {
			String piece = texts.get(i);
			Style style = styles.get(i);
			int p = 0;
			while (p < piece.length()) {
				int global = offset + p;
				if (mi >= matches.size()) {
					appendText(result, piece, p, piece.length(), style, offset, suffixes);
					p = piece.length();
					continue;
				}
				Match match = matches.get(mi);
				if (global < match.start()) {
					int take = Math.min(piece.length() - p, match.start() - global);
					appendText(result, piece, p, p + take, style, offset, suffixes);
					p += take;
				} else {
					if (!inserted) {
						inserted = true;
						result.append(badgeAndName(match.name(), legacyColors));
					}
					int skip = Math.min(piece.length() - p, match.end() - global);
					p += skip;
					if (offset + p >= match.end()) {
						mi++;
						inserted = false;
					}
				}
			}
			offset += piece.length();
		}
		return result;
	}

	/** Appends piece[from, to) in its style; the parts that are an 's after a name get the color of that name's last letter. */
	private static void appendText(MutableComponent result, String piece, int from, int to, Style style, int offset, List<int[]> suffixes) {
		int p = from;
		while (p < to) {
			int global = offset + p;
			int[] inside = null;
			int nextStart = Integer.MAX_VALUE;
			for (int[] suffix : suffixes) {
				if (global >= suffix[0] && global < suffix[1]) {
					inside = suffix;
				} else if (suffix[0] > global) {
					nextStart = Math.min(nextStart, suffix[0]);
				}
			}
			int end = inside != null ? Math.min(to, inside[1] - offset) : (int) Math.min((long) to, (long) nextStart - offset);
			Style used = inside != null ? style.withColor(TextColor.fromRgb(inside[2])) : style;
			result.append(Component.literal(piece.substring(p, end)).withStyle(used));
			p = end;
		}
	}

	/** The color of the last letter of a text (null if it has none). */
	private static TextColor lastColor(Component component) {
		TextColor[] last = {null};
		component.visit((style, piece) -> {
			if (piece.codePoints().anyMatch(Character::isLetterOrDigit)) {
				last[0] = style.getColor(); // a letter, not a symbol or a bracket after the name
			}
			return Optional.empty();
		}, Style.EMPTY);
		return last[0];
	}

	/** Names that were looked at: the result per text object (teams give the same object again and again). */
	private static final java.util.Map<Component, Object[]> LINE_CACHE = new java.util.IdentityHashMap<>();

	/**
	 * applyInText, remembered per text object: for the lines of SkyHanni's tab list, which are asked for in every
	 * frame. The name is put in at the moment the line is drawn, so it keeps its real colors (like in the chat) and
	 * is not cut down to the 16 Minecraft colors.
	 */
	public static synchronized Component applyInTextCached(Component original) {
		if (original == null) {
			return null;
		}
		int version = ModUsers.version();
		Object[] cached = LINE_CACHE.get(original);
		if (cached != null && (int) cached[0] == version) {
			return (Component) cached[1];
		}
		if (LINE_CACHE.size() > 600) {
			LINE_CACHE.clear();
		}
		Component result = replaceNames(original, 1, false);
		LINE_CACHE.put(original, new Object[]{version, result});
		return result;
	}

	/** How often the hook of the tab list of the game ran (and changed a name) since the last /pz tab: to see which tab list is drawn. */
	public static volatile long HOOK_CALLS = 0;
	public static volatile long HOOK_CHANGED = 0;

	/** The lines that Skyblocker's fancy tab list gave to the hooks (for /pz tab): how many, how many changed, the last ones. */
	public static volatile long SKYBLOCKER_CALLS = 0;
	public static volatile long SKYBLOCKER_CHANGED = 0;
	private static final java.util.ArrayDeque<String> SKYBLOCKER_LINES = new java.util.ArrayDeque<>();

	public static synchronized void skyblockerSeen(Component in, Component out) {
		SKYBLOCKER_CALLS++;
		if (in != out) {
			SKYBLOCKER_CHANGED++;
		}
		String line = "'" + in.getString() + "'" + (in == out ? "" : " -> '" + out.getString() + "'");
		if (!SKYBLOCKER_LINES.contains(line)) {
			SKYBLOCKER_LINES.addLast(line);
			while (SKYBLOCKER_LINES.size() > 12) {
				SKYBLOCKER_LINES.removeFirst();
			}
		}
	}

	/** /pz tab: what the tab list shows for every entry and what Parz makes of it (to find why a name is not changed). */
	public static List<String> dumpTab() {
		List<String> lines = new ArrayList<>();
		net.minecraft.client.Minecraft client = net.minecraft.client.Minecraft.getInstance();
		lines.add("Custom Names " + (enabled() ? "ON" : "off") + ", Parz users known: " + ModUsers.names().size());
		lines.add("tab list hook of the game since the last /pz tab: " + HOOK_CALLS + " calls, " + HOOK_CHANGED + " names changed"
				+ " (0 calls while the tab is open = another mod draws the tab list)");
		HOOK_CALLS = 0;
		HOOK_CHANGED = 0;
		lines.add("Skyblocker tab hooks since the last /pz tab: " + SKYBLOCKER_CALLS + " lines seen, " + SKYBLOCKER_CHANGED
				+ " changed (0 seen while its tab is open = the hook is not applied)");
		synchronized (PlayerBadge.class) {
			for (String line : SKYBLOCKER_LINES) {
				lines.add("  skyblocker line: " + line);
			}
			SKYBLOCKER_LINES.clear();
		}
		SKYBLOCKER_CALLS = 0;
		SKYBLOCKER_CHANGED = 0;
		StringBuilder mods = new StringBuilder();
		for (String id : new String[]{"skyblocker", "skyhanni", "odin", "skyblockaddons", "skyocean", "lunar", "ichor"}) {
			if (net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded(id)) {
				mods.append(id).append(' ');
			}
		}
		lines.add("mods that may draw or change the tab list: " + (mods.length() == 0 ? "none found" : mods.toString().trim()));
		if (client.getConnection() == null) {
			lines.add("not connected");
			return lines;
		}
		for (net.minecraft.client.multiplayer.PlayerInfo info : client.getConnection().getOnlinePlayers()) {
			Component shown = info.getTabListDisplayName();
			String profile = info.getProfile().name();
			String text = shown == null ? "" : shown.getString();
			String lower = text.toLowerCase(Locale.ROOT);
			List<String> known = new ArrayList<>();
			for (String candidate : ModUsers.names()) {
				if (lower.contains(candidate) || candidate.equalsIgnoreCase(profile)) {
					known.add(candidate);
				}
			}
			if (known.isEmpty()) {
				continue;
			}
			StringBuilder escaped = new StringBuilder();
			text.codePoints().forEach(cp -> escaped.append(cp < 32 || cp > 126 ? String.format("\\u%04X", cp) : String.valueOf((char) cp)));
			String result;
			try {
				Component byProfile = shown == null ? null : apply(profile, shown, true);
				Component inText = shown == null ? null : applyInText(shown);
				result = "byProfile=" + (byProfile == null ? "-" : byProfile == shown ? "same" : "'" + byProfile.getString() + "'")
						+ " inText=" + (inText == null ? "-" : inText == shown ? "same" : "'" + inText.getString() + "'");
			} catch (RuntimeException e) {
				result = "ERROR " + e;
			}
			lines.add("profile=" + profile + " user=" + ModUsers.isUser(profile) + " known=" + known
					+ " text='" + escaped + "' " + result);
		}
		return lines;
	}

	private static boolean isNameChar(char c) {
		return Character.isLetterOrDigit(c) || c == '_';
	}
}
