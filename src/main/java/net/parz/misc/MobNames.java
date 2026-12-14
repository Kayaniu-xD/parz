package net.parz.misc;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.parz.Debug;
import net.parz.config.ParzConfigDefinition;

import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Your own names for mobs (like the Diana mobs "Minos Inquisitor" or "Gaia Construct"): a word or phrase in the name tag
 * of a mob is replaced by the text you chose, on your screen only. The rest of the name tag (level, health) stays.
 * Rules are made with /pz mobname and saved in config/parz/mobnames.json. In the new name "&c" style color codes work.
 */
public final class MobNames {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path FILE = net.parz.ParzPaths.file("parz-mobnames.json");
	private static final Type LIST_TYPE = new TypeToken<List<Rule>>() {
	}.getType();
	public static final int MAX_RULES = 50;
	public static final int MAX_FROM = 40;
	public static final int MAX_TO = 60;

	public static final class Rule {
		public String from = "";
		public String to = "";
	}

	private static volatile List<Rule> rules = List.of();
	/** The rules as compiled for matching (longest first, lower case); null = make again. */
	private static volatile List<Compiled> compiled = null;

	private record Compiled(String lower, Component replacement) {
	}

	private MobNames() {
	}

	public static void load() {
		try {
			if (Files.exists(FILE)) {
				try (Reader reader = Files.newBufferedReader(FILE)) {
					List<Rule> loaded = GSON.fromJson(reader, LIST_TYPE);
					if (loaded != null) {
						List<Rule> clean = new ArrayList<>(loaded);
						clean.removeIf(rule -> rule == null || rule.from == null || rule.to == null || rule.from.isBlank());
						rules = clean;
						compiled = null;
					}
				}
			}
		} catch (Exception e) {
			Debug.error("mob names", e);
		}
	}

	private static void write() {
		try {
			Files.createDirectories(FILE.getParent());
			try (Writer writer = Files.newBufferedWriter(FILE)) {
				GSON.toJson(rules, LIST_TYPE, writer);
			}
		} catch (Exception e) {
			Debug.error("mob names", e);
		}
	}

	public static List<Rule> list() {
		return rules;
	}

	/** Adds a rule (an existing one for the same text is replaced). Returns an error text or null. */
	public static String put(String from, String to) {
		from = from.trim();
		if (from.isEmpty() || to.isBlank()) {
			return "Both the old and the new name are needed.";
		}
		if (from.length() > MAX_FROM || to.length() > MAX_TO) {
			return "Too long (old name up to " + MAX_FROM + ", new name up to " + MAX_TO + " characters).";
		}
		List<Rule> next = new ArrayList<>(rules);
		String key = from.toLowerCase(Locale.ROOT);
		next.removeIf(rule -> rule.from.toLowerCase(Locale.ROOT).equals(key));
		if (next.size() >= MAX_RULES) {
			return "Up to " + MAX_RULES + " mob names.";
		}
		Rule rule = new Rule();
		rule.from = from;
		rule.to = to.trim();
		next.add(rule);
		rules = next;
		compiled = null;
		write();
		return null;
	}

	/** Removes the rule for this text; false if there was none. */
	public static boolean remove(String from) {
		String key = from.trim().toLowerCase(Locale.ROOT);
		List<Rule> next = new ArrayList<>(rules);
		boolean removed = next.removeIf(rule -> rule.from.toLowerCase(Locale.ROOT).equals(key));
		if (removed) {
			rules = next;
			compiled = null;
			write();
		}
		return removed;
	}

	/** Replaces all rules (from the registry). */
	public static void replaceAll(List<Rule> next) {
		List<Rule> clean = new ArrayList<>();
		for (Rule rule : next) {
			if (rule != null && rule.from != null && rule.to != null && !rule.from.isBlank()
					&& rule.from.length() <= MAX_FROM && rule.to.length() <= MAX_TO && clean.size() < MAX_RULES) {
				clean.add(rule);
			}
		}
		rules = clean;
		compiled = null;
		write();
	}

	public static void clear() {
		rules = List.of();
		compiled = null;
		write();
	}

	private static List<Compiled> compiled() {
		List<Compiled> current = compiled;
		if (current == null) {
			List<Compiled> made = new ArrayList<>();
			for (Rule rule : rules) {
				made.add(new Compiled(rule.from.toLowerCase(Locale.ROOT), withColorCodes(rule.to)));
			}
			made.sort(Comparator.comparingInt((Compiled c) -> c.lower().length()).reversed());
			compiled = made;
			current = made;
		}
		return current;
	}

	/** "&cRed &lbold" -> a text with colors and styles (a color code starts the colors again, like in Minecraft). */
	public static Component withColorCodes(String text) {
		MutableComponent result = Component.literal("");
		Style style = Style.EMPTY;
		StringBuilder part = new StringBuilder();
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			ChatFormatting format = c == '&' && i + 1 < text.length() ? ChatFormatting.getByCode(Character.toLowerCase(text.charAt(i + 1))) : null;
			if (format != null) {
				if (part.length() > 0) {
					result.append(Component.literal(part.toString()).withStyle(style));
					part.setLength(0);
				}
				style = format == ChatFormatting.RESET ? Style.EMPTY : style.applyFormat(format);
				i++;
			} else {
				part.append(c);
			}
		}
		if (part.length() > 0) {
			result.append(Component.literal(part.toString()).withStyle(style));
		}
		return result;
	}

	/** Like apply, for text that is not a name tag (the death message): the same rules. */
	public static Component applyAlways(Component original) {
		return apply(original);
	}

	/** The name tag of a mob with every old name replaced by the new one; the same object if nothing matches. */
	public static Component apply(Component original) {
		if (original == null || !ParzConfigDefinition.MOB_NAMES.isEnabled() || rules.isEmpty()) {
			return original;
		}
		String text = original.getString();
		String lower = text.toLowerCase(Locale.ROOT);
		List<Compiled> all = compiled();
		// where the old names are (the longest rule wins at a place, matches do not overlap)
		List<int[]> hits = new ArrayList<>(); // start, end, rule index
		int at = 0;
		while (at < lower.length()) {
			int found = -1;
			for (int r = 0; r < all.size(); r++) {
				if (lower.startsWith(all.get(r).lower(), at)) {
					found = r;
					break;
				}
			}
			if (found < 0) {
				at++;
			} else {
				int end = at + all.get(found).lower().length();
				hits.add(new int[]{at, end, found});
				at = end;
			}
		}
		if (hits.isEmpty()) {
			return original;
		}
		List<String> texts = new ArrayList<>();
		List<Style> styles = new ArrayList<>();
		original.visit((style, piece) -> {
			texts.add(piece);
			styles.add(style);
			return Optional.empty();
		}, Style.EMPTY);
		MutableComponent result = Component.literal("");
		int offset = 0;
		int hi = 0;
		boolean inserted = false;
		for (int i = 0; i < texts.size(); i++) {
			String piece = texts.get(i);
			Style style = styles.get(i);
			int p = 0;
			while (p < piece.length()) {
				int global = offset + p;
				if (hi >= hits.size() || global < hits.get(hi)[0]) {
					int stop = hi >= hits.size() ? piece.length() : Math.min(piece.length(), hits.get(hi)[0] - offset);
					result.append(Component.literal(piece.substring(p, stop)).withStyle(style));
					p = stop;
				} else {
					int[] hit = hits.get(hi);
					if (!inserted) {
						inserted = true;
						// the new name starts in the style of the first letter of the old one
						result.append(Component.literal("").withStyle(style).append(all.get(hit[2]).replacement()));
					}
					int skip = Math.min(piece.length() - p, hit[1] - global);
					p += skip;
					if (offset + p >= hit[1]) {
						hi++;
						inserted = false;
					}
				}
			}
			offset += piece.length();
		}
		return result;
	}
}
