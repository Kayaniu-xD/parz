package net.parz.pv;

import com.mojang.serialization.Dynamic;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.util.datafix.fixes.References;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.TooltipDisplay;
import net.parz.Debug;
import net.parz.mixin.ItemModelListAccessor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Turns an item of the SkyBlock API into a real item of the game, so it looks and reads like in your own inventory.
 * The API still uses the item format of old Minecraft versions; the game's own converter brings it up to date.
 */
final class PvItems {
	/** The data version of that old format. */
	private static final int OLD = 99;
	/** Items brought up to date already (the slow part), by their old data. */
	private static final Map<CompoundTag, Tag> upgraded = new ConcurrentHashMap<>();
	private static final ExecutorService worker = Executors.newSingleThreadExecutor(runnable -> {
		Thread thread = new Thread(runnable, "parz-pv-items");
		thread.setDaemon(true);
		thread.setPriority(Thread.MIN_PRIORITY);
		return thread;
	});
	/** Lines the game would add under the description; SkyBlock's own description says what an item does. */
	private static final List<DataComponentType<?>> HIDDEN = List.of(DataComponents.ATTRIBUTE_MODIFIERS,
			DataComponents.ENCHANTMENTS, DataComponents.STORED_ENCHANTMENTS, DataComponents.UNBREAKABLE, DataComponents.DYED_COLOR,
			DataComponents.POTION_CONTENTS, DataComponents.BANNER_PATTERNS, DataComponents.FIREWORKS,
			DataComponents.CHARGED_PROJECTILES, DataComponents.JUKEBOX_PLAYABLE);

	private PvItems() {
	}

	/** Brings all items of a profile up to date in the background, so that opening a storage does not stutter. */
	static void prepare(PvDetails details) {
		worker.execute(() -> {
			for (PvDetails.Storage storage : details.storages()) {
				for (PvDetails.Page page : storage.pages()) {
					for (PvDetails.Item item : page.slots()) {
						if (item != null) {
							try {
								upgrade(item.data());
							} catch (RuntimeException e) {
								Debug.error("profile viewer item", e);
							}
						}
					}
				}
			}
		});
	}

	/** The item in the format of this version of the game (any thread). */
	private static Tag upgrade(CompoundTag data) {
		Tag known = upgraded.get(data);
		if (known != null) {
			return known;
		}
		CompoundTag old = data.copy();
		old.remove("components");
		Tag current = DataFixers.getDataFixer().update(References.ITEM_STACK, new Dynamic<>(NbtOps.INSTANCE, (Tag) old), OLD,
				SharedConstants.getCurrentVersion().dataVersion().version()).getValue();
		if (upgraded.size() > 6000) {
			upgraded.clear();
		}
		upgraded.put(data, current);
		return current;
	}

	/** The item to show; a barrier with the item's name if it cannot be converted. Call on the game thread. */
	static ItemStack stack(PvDetails.Item item) {
		Minecraft client = Minecraft.getInstance();
		CompoundTag data = item.data();
		CompoundTag tag = data.getCompoundOrEmpty("tag");
		ItemStack stack = ItemStack.EMPTY;
		try {
			Tag current = upgrade(data);
			if (client.level != null) {
				stack = ItemStack.CODEC.parse(client.level.registryAccess().createSerializationContext(NbtOps.INSTANCE), current)
						.result().orElse(ItemStack.EMPTY);
			}
		} catch (Exception e) {
			Debug.error("profile viewer item", e);
		}
		if (stack.isEmpty()) {
			stack = new ItemStack(Items.BARRIER);
		}

		// name and description exactly as SkyBlock writes them
		CompoundTag display = tag.getCompoundOrEmpty("display");
		String name = display.getStringOr("Name", "");
		if (!name.isEmpty()) {
			stack.set(DataComponents.CUSTOM_NAME, line(name));
		}
		List<Component> lore = new ArrayList<>();
		for (Tag entry : display.getListOrEmpty("Lore")) {
			entry.asString().ifPresent(text -> {
				if (lore.size() < 256) {
					lore.add(line(text));
				}
			});
		}
		stack.set(DataComponents.LORE, new ItemLore(lore));
		if (!display.contains("color")) {
			stack.remove(DataComponents.DYED_COLOR); // the converter notes a color for every item that hides it
		}
		TooltipDisplay shown = stack.getOrDefault(DataComponents.TOOLTIP_DISPLAY, TooltipDisplay.DEFAULT);
		for (DataComponentType<?> type : HIDDEN) {
			shown = shown.withHidden(type, true);
		}
		stack.set(DataComponents.TOOLTIP_DISPLAY, shown);
		// the SkyBlock data where it is in the live game, so looks chosen in /pz custom show here too
		CompoundTag extra = tag.getCompoundOrEmpty("ExtraAttributes");
		if (!extra.isEmpty()) {
			stack.set(DataComponents.CUSTOM_DATA, CustomData.of(extra.copy()));
		}

		// the models and tooltip frames of Hypixel's resource pack, if that pack is loaded
		CompoundTag components = data.getCompoundOrEmpty("components");
		Identifier model = Identifier.tryParse(components.getStringOr("minecraft:item_model", ""));
		if (model != null && !model.getPath().isEmpty()
				&& ((ItemModelListAccessor) client.getModelManager()).parz$itemModels().containsKey(model)) {
			stack.set(DataComponents.ITEM_MODEL, model);
		}
		Identifier style = Identifier.tryParse(components.getStringOr("minecraft:tooltip_style", ""));
		if (style != null && !style.getPath().isEmpty() && client.getResourceManager().getResource(Identifier.fromNamespaceAndPath(
				style.getNamespace(), "textures/gui/sprites/tooltip/" + style.getPath() + "_frame.png")).isPresent()) {
			stack.set(DataComponents.TOOLTIP_STYLE, style);
		}
		return stack;
	}

	private static Component line(String text) {
		return Component.literal(text).withStyle(style -> style.withItalic(false).withColor(0xFFFFFF));
	}
}
