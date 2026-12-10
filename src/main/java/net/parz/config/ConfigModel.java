package net.parz.config;

import net.parz.license.License;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Data model for the menu: categories (with optional sub categories) and on/off toggles.
 */
public final class ConfigModel {
	private ConfigModel() {
	}

	public static final class Category {
		public final String name;
		public final String description;
		public final Category parent;
		public final List<Category> children = new ArrayList<>();
		public final List<Toggle> toggles = new ArrayList<>();
		public boolean expanded = false;
		/** True for the "Update" category: the page shows the version status and the update buttons. */
		public boolean updatePage = false;

		public Category(String name, String description, Category parent) {
			this.name = name;
			this.description = description;
			this.parent = parent;
		}

		/** Adds a sub category and returns it. */
		public Category sub(String name, String description) {
			Category child = new Category(name, description, this);
			children.add(child);
			return child;
		}

		/** Adds an on/off toggle to this category and returns it. */
		public Toggle toggle(String key, String name, String description, boolean defaultValue) {
			Toggle toggle = new Toggle(key, name, description, defaultValue);
			toggles.add(toggle);
			return toggle;
		}

		public boolean matches(String query) {
			if (query.isEmpty() || name.toLowerCase(Locale.ROOT).contains(query)) {
				return true;
			}
			for (Toggle toggle : toggles) {
				if (toggle.matches(query)) {
					return true;
				}
			}
			for (Category child : children) {
				if (child.matches(query)) {
					return true;
				}
			}
			return false;
		}
	}

	/** The colors to choose from for a setting with a color. */
	public static final int[] PALETTE = {
			0x55FF55, 0x00AA00, 0x55FFFF, 0x00AAAA, 0x5555FF, 0xAA00AA, 0xFF55FF, 0xFF5555,
			0xAA0000, 0xFFAA00, 0xFFFF55, 0xFFFFFF, 0xAAAAAA, 0x000000};

	public static final class Toggle {
		public final String key;
		public final String name;
		public final String description;
		public final boolean defaultValue;
		/** 0 = off, 1 = on; used for the sliding animation. */
		public float animation;
		/** A toggle that is switched off when this one is switched on (two choices of the same setting), or null. */
		public Toggle exclusiveWith;
		/** True for the few settings that also count while the mod is locked (the updates). */
		private boolean evenLocked = false;
		/** The key of the color that goes with this setting (chosen under it in the menu), or null for none. */
		public String colorKey;
		public int defaultColor;

		public Toggle(String key, String name, String description, boolean defaultValue) {
			this.key = key;
			this.name = name;
			this.description = description;
			this.defaultValue = defaultValue;
		}

		public boolean isEnabled() {
			// without the key every feature is off, whatever is saved
			return (evenLocked || License.unlocked()) && ParzConfig.get(key, defaultValue);
		}

		/** This setting also counts while the mod is locked. */
		public Toggle evenLocked() {
			evenLocked = true;
			return this;
		}

		/** This setting has a color too (a row of colors under it in the menu). */
		public Toggle withColor(String key, int rgb) {
			colorKey = key;
			defaultColor = rgb & 0xFFFFFF;
			return this;
		}

		/** The chosen color as 0xAARRGGBB (fully opaque). */
		public int color() {
			return 0xFF000000 | (colorKey == null ? defaultColor : ParzConfig.getInt(colorKey, defaultColor) & 0xFFFFFF);
		}

		public void setColor(int rgb) {
			if (colorKey != null) {
				ParzConfig.setInt(colorKey, rgb & 0xFFFFFF);
			}
		}

		public void flip() {
			boolean on = !isEnabled();
			if (on && exclusiveWith != null) {
				ParzConfig.set(exclusiveWith.key, false);
			}
			ParzConfig.set(key, on);
		}

		public boolean matches(String query) {
			return query.isEmpty()
					|| name.toLowerCase(Locale.ROOT).contains(query)
					|| description.toLowerCase(Locale.ROOT).contains(query);
		}
	}
}
