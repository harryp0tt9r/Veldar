package dev.veldar.item;

import java.util.function.Consumer;

import dev.veldar.master.MasterDef;
import dev.veldar.master.Masters;
import dev.veldar.shrine.MasterImprint;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;

/** Casts and blanks carry the same stable master ID as the shrine reward. */
public final class MasterForgePart extends Item {
	MasterForgePart(Properties properties) {
		super(properties);
	}

	public static boolean supported(MasterDef def) {
		return def.item() == VeldarItems.DRY_WIND;
	}

	public static boolean hasSupportedMaster(ItemStack stack) {
		var id = stack.get(MasterImprint.MASTER);
		return id != null && Masters.byId(id).filter(MasterForgePart::supported).isPresent();
	}

	@Override
	public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display,
			Consumer<Component> lines, TooltipFlag flag) {
		var id = stack.get(MasterImprint.MASTER);
		if (id == null) return;
		Masters.byId(id).ifPresent(master -> lines.accept(Component.translatable("tooltip.veldar.master_imprint.master",
			Component.translatable(master.nameKey())).withStyle(ChatFormatting.GRAY)));
	}
}
