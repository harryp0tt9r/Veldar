package dev.veldar.item;

import java.util.function.Consumer;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;

import dev.veldar.artifact.OpalData;

final class OpalItem extends Item {
	OpalItem(Properties properties) {
		super(properties);
	}

	@Override
	public boolean isFoil(ItemStack stack) {
		return OpalData.fromItem(stack).charge() == OpalData.FULL || super.isFoil(stack);
	}

	@Override
	public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display,
			Consumer<Component> lines, TooltipFlag flag) {
		var opal = OpalData.fromItem(stack);
		var type = opal.type().map(id -> Component.translatable("veldar.opal.type." + id.getPath()))
			.orElseGet(() -> Component.translatable("veldar.opal.clean"));
		lines.accept(Component.translatable("veldar.opal.tooltip", type, opal.charge()).withStyle(ChatFormatting.GRAY));
	}
}
