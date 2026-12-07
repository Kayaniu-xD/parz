package net.parz.mixin;

import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Lets the storage overlay move the slots of an open Ender Chest page or backpack into its own layout. */
@Mixin(Slot.class)
public interface SlotAccessor {
	@Mutable
	@Accessor("x")
	void parz$setX(int x);

	@Mutable
	@Accessor("y")
	void parz$setY(int y);
}
