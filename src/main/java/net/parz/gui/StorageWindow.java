package net.parz.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;

/**
 * The window of the storage menu or of an open Ender Chest page / backpack, in the style of the Parz website. It is an
 * ordinary screen like /pz (not a container screen, so item lists of other mods do not show on it). The container
 * screen the server opened is only kept for its menu: the menu is the real one, this window draws its slots and sends
 * the clicks (see StorageView).
 */
public final class StorageWindow extends Screen {
	private final AbstractContainerScreen<?> backing;
	private final boolean page;

	public StorageWindow(AbstractContainerScreen<?> backing, boolean page) {
		super(backing.getTitle());
		this.backing = backing;
		this.page = page;
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		super.extractRenderState(graphics, mouseX, mouseY, delta);
		net.parz.Debug.guard("storage window", () -> {
			if (page) {
				StorageView.renderPage(this, backing, graphics, mouseX, mouseY);
			} else {
				StorageView.render(this, backing, graphics, mouseX, mouseY);
			}
		});
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (page) {
			return StorageView.pageClick(this, backing, event.x(), event.y(), event.button(), event.hasShiftDown(), doubleClick);
		}
		return StorageView.click(event.x(), event.y(), event.button(), event.hasShiftDown());
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		return StorageView.scroll(mouseX, mouseY, scrollY);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (StorageView.key(event)) {
			return true; // typed into the search box
		}
		if (page && StorageView.pageKey(backing, event)) {
			return true;
		}
		if (minecraft.options.keyInventory.matches(event)) {
			onClose();
			return true;
		}
		return super.keyPressed(event);
	}

	@Override
	public void tick() {
		super.tick();
		Minecraft client = Minecraft.getInstance();
		if (client.player != null && (!client.player.isAlive() || client.player.isRemoved())) {
			client.player.closeContainer();
		}
	}

	/** Like the normal container screen: tells the server the menu is closed. */
	@Override
	public void onClose() {
		if (minecraft.player != null) {
			minecraft.player.closeContainer();
		}
		super.onClose();
	}

	@Override
	public void removed() {
		if (minecraft != null && minecraft.player != null) {
			backing.getMenu().removed(minecraft.player);
		}
		super.removed();
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
