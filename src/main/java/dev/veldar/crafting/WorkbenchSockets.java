package dev.veldar.crafting;

import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import dev.veldar.Veldar;

final class WorkbenchSockets {
	static final TagKey<Item> WORLD_SHARDS = TagKey.create(Registries.ITEM, Veldar.id("crystal_shards"));
	static final TagKey<Item> CRYSTALS = TagKey.create(Registries.ITEM, Veldar.id("workbench_crystals"));
	static final int COUNT = 5;

	private WorkbenchSockets() {
	}

	static boolean mayPlace(Container items, int target, ItemStack stack) {
		if (!stack.is(CRYSTALS) || !StationRecipe.canUseIngredient(stack)) return false;
		for (int index = WorkbenchBlockEntity.SOCKETS; index < WorkbenchBlockEntity.SIZE; index++) {
			if (index != target && items.getItem(index).is(stack.getItem())) return false;
		}
		return true;
	}
}
