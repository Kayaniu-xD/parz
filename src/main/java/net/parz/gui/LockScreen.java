package net.parz.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.parz.license.License;

/** Shown instead of the menus of Parz while the mod is locked: the key is typed or pasted here. */
public class LockScreen extends Screen {
	private static final int WIDTH = 260;
	private static final int HEIGHT = 118;

	private EditBox key;
	private boolean wrong = false;
	private boolean checking = false;
	private int left;
	private int top;

	public LockScreen() {
		super(Component.literal("Parz is locked"));
	}

	@Override
	protected void init() {
		left = (width - WIDTH) / 2;
		top = (height - HEIGHT) / 2;
		String typed = key == null ? "" : key.getValue();
		key = new EditBox(font, left + 10, top + 44, WIDTH - 20, 18, Component.literal("Key"));
		key.setMaxLength(64);
		key.setValue(typed);
		key.setResponder(text -> wrong = false);
		addRenderableWidget(key);
		addRenderableWidget(Button.builder(Component.literal("Unlock"), button -> submit())
				.bounds(left + 10, top + 88, (WIDTH - 24) / 2, 20).build());
		addRenderableWidget(Button.builder(Component.literal("Close"), button -> onClose())
				.bounds(left + 14 + (WIDTH - 24) / 2, top + 88, (WIDTH - 24) / 2, 20).build());
		setFocused(key);
	}

	/** The registry is asked for the current key first, so the answer takes a moment. */
	private void submit() {
		if (checking) {
			return;
		}
		checking = true;
		wrong = false;
		Minecraft client = Minecraft.getInstance();
		License.enter(key.getValue()).thenAccept(right -> client.execute(() -> {
			checking = false;
			wrong = !right;
			if (!right) {
				return;
			}
			if (client.player != null) {
				client.player.sendSystemMessage(unlockedMessage());
			}
			if (client.gui.screen() == this) {
				client.gui.setScreen(new ParzConfigScreen());
			}
		}));
	}

	/** What the chat says after the right key. */
	public static Component unlockedMessage() {
		return Component.literal(License.saved() ? "[Parz] Unlocked. The key is saved, you don't have to enter it again."
				: "[Parz] Unlocked, but the key could not be saved: you have to enter it again after a restart.")
				.withStyle(License.saved() ? net.minecraft.ChatFormatting.GREEN : net.minecraft.ChatFormatting.YELLOW);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		graphics.fill(left, top, left + WIDTH, top + HEIGHT, 0xF0202127);
		graphics.outline(left, top, WIDTH, HEIGHT, 0xFF4A4B55);
		graphics.centeredText(font, "Parz is locked", left + WIDTH / 2, top + 10, 0xFFFFD24A);
		graphics.centeredText(font, License.outdated() ? "The key was changed: enter the new one."
				: "Enter your key to unlock all features.", left + WIDTH / 2, top + 26, 0xFFE0E0E0);
		graphics.centeredText(font, checking ? "Checking ..." : wrong ? "This key is not right."
				: "Paste with Ctrl+V. It is saved after you unlock.", left + WIDTH / 2, top + 70,
				wrong && !checking ? 0xFFFF5555 : 0xFF9A9A9A);
		super.extractRenderState(graphics, mouseX, mouseY, delta);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (event.isConfirmation()) {
			submit();
			return true;
		}
		return super.keyPressed(event);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
