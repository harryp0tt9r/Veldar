package dev.veldar.crafting;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

final class StationCrystalColors {
	private static final int UNKNOWN_CRYSTAL = 0xb5b3a5;

	private StationCrystalColors() {
	}

	static int of(ItemStack stack) {
		if (stack.isEmpty()) return 0;
		if (stack.is(Items.AMETHYST_SHARD)) return 0xb586dc;
		if (stack.is(Items.PRISMARINE_CRYSTALS)) return 0x79c4b0;
		var id = BuiltInRegistries.ITEM.getKey(stack.getItem());
		if (!id.getNamespace().equals("veldar")) return UNKNOWN_CRYSTAL;
		return switch (id.getPath()) {
			case "jacinth_shard", "cut_jacinth" -> 0xe16e6a;
			case "serpentine_shard", "cut_serpentine" -> 0xa2bb68;
			case "rock_crystal_shard", "cut_rock_crystal" -> 0xa9d7ea;
			case "morion_shard", "cut_morion" -> 0x8e71a9;
			case "amber_shard", "cut_amber" -> 0xf2a547;
			default -> UNKNOWN_CRYSTAL;
		};
	}
}
