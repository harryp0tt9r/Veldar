package dev.veldar.shrine;

import java.util.Optional;
import java.util.function.Consumer;

import dev.veldar.Veldar;
import dev.veldar.master.MasterDef;
import dev.veldar.master.Masters;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;

/** The named imprint used by the forge recipe. Its master component also identifies keys and forge parts. */
public final class MasterImprint extends Item {
	private static final Identifier ID = Veldar.id("master_imprint");
	public static final DataComponentType<Identifier> MASTER = Registry.register(BuiltInRegistries.DATA_COMPONENT_TYPE,
		ID, DataComponentType.<Identifier>builder().persistent(Identifier.CODEC).networkSynchronized(Identifier.STREAM_CODEC).build());
	public static final MasterImprint ITEM = Registry.register(BuiltInRegistries.ITEM, ID,
		new MasterImprint(new Properties().setId(ResourceKey.create(Registries.ITEM, ID))));

	private MasterImprint(Properties properties) {
		super(properties);
	}

	static void init() {
	}

	public static ItemStack create(Identifier master) {
		if (Masters.byId(master).isEmpty()) throw new IllegalArgumentException("Unknown imprint master " + master);
		var item = new ItemStack(ITEM);
		item.set(MASTER, master);
		return item;
	}

	public static Optional<MasterDef> master(ItemStack stack) {
		Identifier id = stack.get(MASTER);
		return stack.is(ITEM) && id != null ? Masters.byId(id) : Optional.empty();
	}

	@Override
	public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display,
			Consumer<Component> lines, TooltipFlag flag) {
		master(stack).ifPresent(master -> lines.accept(Component.translatable("tooltip.veldar.master_imprint.master",
			Component.translatable(master.nameKey())).withStyle(ChatFormatting.GRAY)));
	}
}
