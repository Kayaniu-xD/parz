package net.parz.misc;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.parz.Debug;
import net.parz.config.ParzConfigDefinition;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The chat message when a mob kills you ("You were killed by Empyrean Gaia Construct."), on your screen only:
 * <ul>
 * <li>the name of the mob follows your mob names (/pz mobname), like over the mob itself;</li>
 * <li>with /pz deathmsg you can replace the whole message by your own text; {mob} stands for the (renamed) mob.</li>
 * </ul>
 * The text is saved in config/parz/deathmsg.txt. In the text "&amp;c" style color codes work.
 */
public final class DeathMessage {
	private static final Path FILE = net.parz.ParzPaths.file("parz-deathmsg.txt");
	public static final int MAX_LENGTH = 200;
	private static final Pattern KILLED = Pattern.compile("^[^\\p{L}\\p{N}]*You were killed by (.+?)\\.?(?:\\s*\\(\\d+\\))?\\s*$");

	private static volatile String text = "";

	private DeathMessage() {
	}

	public static void load() {
		try {
			if (Files.exists(FILE)) {
				text = Files.readString(FILE, StandardCharsets.UTF_8).trim();
			}
		} catch (Exception e) {
			Debug.error("death message", e);
		}
	}

	public static String text() {
		return text;
	}

	/** Sets the custom message ("" removes it). Returns an error text or null. */
	public static String set(String next) {
		next = next.trim();
		if (next.length() > MAX_LENGTH) {
			return "Too long (up to " + MAX_LENGTH + " characters).";
		}
		text = next;
		try {
			Files.createDirectories(FILE.getParent());
			Files.writeString(FILE, next, StandardCharsets.UTF_8);
		} catch (Exception e) {
			Debug.error("death message", e);
		}
		return null;
	}

	/** True for the chat message "You were killed by <mob>." (with the symbol in front of it that SkyBlock adds). */
	public static boolean isDeathMessage(String plain) {
		return plain != null && plain.length() < 250 && KILLED.matcher(plain).matches();
	}

	/** The death message of this chat line with your mob names and your own text; the same object if it is no death message. */
	public static Component apply(Component message) {
		try {
			if (message == null || !ParzConfigDefinition.DEATH_MESSAGE.isEnabled()) {
				return message;
			}
			String plain = message.getString();
			Matcher m = KILLED.matcher(plain);
			if (plain.length() >= 250 || !m.matches()) {
				return message;
			}
			// the mob name in the style it has in the message
			String killer = m.group(1);
			int start = m.start(1);
			Style killerStyle = styleAt(message, start);
			Component mob = MobNames.applyAlways(Component.literal(killer).withStyle(killerStyle));
			if (text.isBlank()) {
				return MobNames.applyAlways(message);
			}
			return fill(text, mob);
		} catch (RuntimeException e) {
			return message;
		}
	}

	private static Style styleAt(Component message, int index) {
		List<Style> found = new ArrayList<>();
		int[] position = {0};
		message.visit((style, piece) -> {
			if (found.isEmpty() && index < position[0] + piece.length()) {
				found.add(style);
			}
			position[0] += piece.length();
			return Optional.empty();
		}, Style.EMPTY);
		return found.isEmpty() ? Style.EMPTY : found.get(0);
	}

	/** The custom text with "&c" colors, {mob} replaced by the mob. */
	private static Component fill(String template, Component mob) {
		MutableComponent result = Component.literal("");
		int at = 0;
		while (true) {
			int next = template.indexOf("{mob}", at);
			if (next < 0) {
				result.append(MobNames.withColorCodes(template.substring(at)));
				return result;
			}
			result.append(MobNames.withColorCodes(template.substring(at, next)));
			result.append(mob);
			at = next + "{mob}".length();
		}
	}
}
