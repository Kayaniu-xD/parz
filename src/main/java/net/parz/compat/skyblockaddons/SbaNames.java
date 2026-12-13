package net.parz.compat.skyblockaddons;

import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.network.chat.Component;

/** The lines of the tab list that were given a custom name: the text now shown and the text it was before. */
public final class SbaNames {
	private static final Map<String, String> ORIGINAL_OF_SHOWN = new LinkedHashMap<>();
	private static final Map<String, Component> COMPONENT_OF_PLAIN = new LinkedHashMap<>();

	private SbaNames() {
	}

	public static synchronized void remember(String shown, String original, Component shownComponent) {
		if (ORIGINAL_OF_SHOWN.size() > 400) {
			ORIGINAL_OF_SHOWN.clear();
		}
		if (COMPONENT_OF_PLAIN.size() > 400) {
			COMPONENT_OF_PLAIN.clear();
		}
		ORIGINAL_OF_SHOWN.put(shown, original);
		COMPONENT_OF_PLAIN.put(plain(shown), shownComponent);
	}

	/** The original text of a line, or the line itself if it was not changed. */
	public static synchronized String original(String shown) {
		return ORIGINAL_OF_SHOWN.getOrDefault(shown, shown);
	}

	/**
	 * The styled name (with its hex colors) for a line as SkyblockerAddons draws it, or null. SBA turns the name into text
	 * with section sign codes, which only know the 16 game colors: a hex color is lost there and the line comes out white.
	 */
	public static synchronized Component styled(String line) {
		return COMPONENT_OF_PLAIN.get(plain(line));
	}

	private static String plain(String text) {
		StringBuilder out = new StringBuilder(text.length());
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (c == '§' && i + 1 < text.length()) {
				i++;
				continue;
			}
			out.append(c);
		}
		return out.toString().strip();
	}
}
