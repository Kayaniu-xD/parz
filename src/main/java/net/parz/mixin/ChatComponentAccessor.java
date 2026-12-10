package net.parz.mixin;

import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.util.List;

/** The lines of the chat as they are on screen and where the chat is scrolled to (for copying a message, see ChatCopy). */
@Mixin(ChatComponent.class)
public interface ChatComponentAccessor {
	@Accessor("trimmedMessages")
	List<GuiMessage.Line> parz$lines();

	@Accessor("chatScrollbarPos")
	int parz$scroll();

	@Invoker("getScale")
	double parz$scale();

	@Invoker("getWidth")
	int parz$width();
}
