package net.parz.chat;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.util.Mth;
import net.parz.config.ParzConfigDefinition;
import net.parz.mixin.ChatComponentAccessor;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import java.util.regex.Pattern;

/**
 * Copies a chat message: right click on it in the open chat copies the whole message as plain text, shift + right click
 * copies it with the color codes (&c, &l ...; colors that are no Minecraft color as &#RRGGBB). A message over several
 * lines is copied whole. Names changed by Custom Names are copied as they really are.
 */
public final class ChatCopy {
	private static final Pattern FORMATTING = Pattern.compile("§.");
	/** The message as the server sent it, for the messages whose names were changed by Custom Names (shown -> original). */
	private static final Map<Component, Component> ORIGINAL = Collections.synchronizedMap(new WeakHashMap<>());

	private ChatCopy() {
	}

	/** Remembers the message before Custom Names changed it (called by ChatBadgeMixin). */
	public static void remember(Component shown, Component original) {
		if (shown != original) {
			ORIGINAL.put(shown, original);
		}
	}

	/** Copies the message under the mouse. Returns true if there was one (the click is then used up). */
	public static boolean copyAt(double mouseX, double mouseY, boolean withColors) {
		if (!ParzConfigDefinition.CHAT_COPY.isEnabled()) {
			return false;
		}
		Minecraft client = Minecraft.getInstance();
		GuiMessage message = messageAt(client, mouseX, mouseY);
		if (message == null) {
			return false;
		}
		Component content = ORIGINAL.getOrDefault(message.content(), message.content());
		String text = withColors ? withCodes(content) : FORMATTING.matcher(content.getString()).replaceAll("");
		if (text.isEmpty()) {
			return false;
		}
		client.keyboardHandler.setClipboard(text);
		client.gui.hud.setOverlayMessage(Component.literal(withColors ? "Copied the message with color codes" : "Copied the message")
				.withStyle(ChatFormatting.GREEN), false);
		return true;
	}

	/**
	 * The message whose line is under the mouse, or null. The same layout as ChatComponent draws it: scaled by the chat
	 * scale, 4 pixels in from the left, the newest line at the bottom, 40 pixels above the bottom of the screen.
	 */
	private static GuiMessage messageAt(Minecraft client, double mouseX, double mouseY) {
		ChatComponent chat = client.gui.hud.getChat();
		ChatComponentAccessor access = (ChatComponentAccessor) chat;
		List<GuiMessage.Line> lines = access.parz$lines();
		if (lines.isEmpty()) {
			return null;
		}
		float scale = (float) access.parz$scale();
		if (scale <= 0) {
			return null;
		}
		int width = Mth.ceil(access.parz$width() / scale);
		int bottom = Mth.floor((client.getWindow().getGuiScaledHeight() - 40) / scale);
		double spacing = client.options.chatLineSpacing().get();
		int lineHeight = (int) (9 * (spacing + 1.0));
		if (lineHeight <= 0) {
			return null;
		}
		double x = mouseX / scale - 4;
		double y = mouseY / scale;
		if (x < -4 || x >= width + 8 || y >= bottom) {
			return null;
		}
		int row = (int) Math.ceil((bottom - y) / lineHeight) - 1; // 0 = the line at the bottom
		int scroll = access.parz$scroll();
		int shown = Math.min(lines.size() - scroll, chat.getLinesPerPage());
		if (row < 0 || row >= shown) {
			return null;
		}
		return lines.get(row + scroll).parent();
	}

	/** The text with the color codes of Minecraft written as &: &c red, &l bold, &r back to normal, &#RRGGBB other colors. */
	static String withCodes(Component component) {
		StringBuilder out = new StringBuilder();
		String[] last = {"&r"};
		component.visit((style, text) -> {
			if (text.isEmpty()) {
				return Optional.empty();
			}
			String codes = codesOf(style);
			if (!codes.equals(last[0])) {
				out.append(codes);
				last[0] = codes;
			}
			out.append(text.replace('§', '&'));
			return Optional.empty();
		}, Style.EMPTY);
		String result = out.toString();
		return result.startsWith("&r") ? result.substring(2) : result;
	}

	/** The codes of one piece of text: its color (or &r without one, which also ends bold etc.) and then its formats. */
	private static String codesOf(Style style) {
		StringBuilder codes = new StringBuilder();
		codes.append(colorCode(style.getColor()));
		if (style.isObfuscated()) {
			codes.append("&k");
		}
		if (style.isBold()) {
			codes.append("&l");
		}
		if (style.isStrikethrough()) {
			codes.append("&m");
		}
		if (style.isUnderlined()) {
			codes.append("&n");
		}
		if (style.isItalic()) {
			codes.append("&o");
		}
		return codes.toString();
	}

	private static String colorCode(TextColor color) {
		if (color == null) {
			return "&r";
		}
		int value = color.getValue() & 0xFFFFFF;
		for (int i = 0; i < LEGACY_RGB.length; i++) {
			if (LEGACY_RGB[i] == value) {
				return "&" + LEGACY_CODES.charAt(i);
			}
		}
		return String.format("&#%06X", value);
	}

	/** The 16 colors of Minecraft and their codes (&0 black ... &f white). */
	private static final String LEGACY_CODES = "0123456789abcdef";
	private static final int[] LEGACY_RGB = {
			0x000000, 0x0000AA, 0x00AA00, 0x00AAAA, 0xAA0000, 0xAA00AA, 0xFFAA00, 0xAAAAAA,
			0x555555, 0x5555FF, 0x55FF55, 0x55FFFF, 0xFF5555, 0xFF55FF, 0xFFFF55, 0xFFFFFF};
}
