package dev.veldar.crafting;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

public final class StationCrystalColors {
	static final int JACINTH = 0xe16e6a;
	static final int SERPENTINE = 0xa2bb68;
	static final int ROCK_CRYSTAL = 0xa9d7ea;
	static final int MORION = 0x8e71a9;
	static final int AMBER = 0xf2a547;
	private static final int UNKNOWN_CRYSTAL = 0xb5b3a5;

	private StationCrystalColors() {
	}

	public static int of(ItemStack stack) {
		if (stack.isEmpty()) return 0;
		if (stack.is(Items.AMETHYST_SHARD)) return 0xb586dc;
		if (stack.is(Items.PRISMARINE_CRYSTALS)) return 0x79c4b0;
		var id = BuiltInRegistries.ITEM.getKey(stack.getItem());
		if (!id.getNamespace().equals("veldar")) return UNKNOWN_CRYSTAL;
		return switch (id.getPath()) {
			case "jacinth_shard", "cut_jacinth" -> JACINTH;
			case "serpentine_shard", "cut_serpentine" -> SERPENTINE;
			case "rock_crystal_shard", "cut_rock_crystal" -> ROCK_CRYSTAL;
			case "morion_shard", "cut_morion" -> MORION;
			case "amber_shard", "cut_amber" -> AMBER;
			case "opal" -> 0xd7bcd6;
			default -> UNKNOWN_CRYSTAL;
		};
	}
}
