package net.parz.compat.skyblockaddons;

import java.util.LinkedHashMap;
import java.util.Map;

/** The lines of the tab list that were given a custom name: the text now shown and the text it was before. */
public final class SbaNames {
	private static final Map<String, String> ORIGINAL_OF_SHOWN = new LinkedHashMap<>();

	private SbaNames() {
	}

	public static synchronized void remember(String shown, String original) {
		if (ORIGINAL_OF_SHOWN.size() > 400) {
			ORIGINAL_OF_SHOWN.clear();
		}
		ORIGINAL_OF_SHOWN.put(shown, original);
	}

	/** The original text of a line, or the line itself if it was not changed. */
	public static synchronized String original(String shown) {
		return ORIGINAL_OF_SHOWN.getOrDefault(shown, shown);
	}
}
