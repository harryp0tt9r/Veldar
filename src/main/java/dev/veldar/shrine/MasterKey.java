package dev.veldar.shrine;

import java.util.function.Consumer;

import dev.veldar.Veldar;
import dev.veldar.master.Masters;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;

final class MasterKey extends Item {
	private static final Identifier ID = Veldar.id("master_key");
	static final MasterKey ITEM = Registry.register(BuiltInRegistries.ITEM, ID,
		new MasterKey(new Properties().setId(ResourceKey.create(Registries.ITEM, ID))));

	private MasterKey(Properties properties) {
		super(properties);
	}

	static void init() {
	}

	static ItemStack create(Identifier master) {
		var stack = new ItemStack(ITEM);
		stack.set(MasterImprint.MASTER, master);
		return stack;
	}

	@Override
	public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display,
			Consumer<Component> lines, TooltipFlag flag) {
		var id = stack.get(MasterImprint.MASTER);
		if (id != null) Masters.byId(id).ifPresent(master -> lines.accept(Component.translatable(
			"tooltip.veldar.master_imprint.master", Component.translatable(master.nameKey())).withStyle(ChatFormatting.GRAY)));
	}
}
