package dev.veldar.crafting;

import com.mojang.serialization.MapCodec;

import dev.veldar.item.MasterForgePart;
import dev.veldar.item.VeldarItems;
import dev.veldar.shrine.MasterImprint;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.level.Level;

final class MasterMoldRecipe extends CustomRecipe {
	static final MapCodec<MasterMoldRecipe> CODEC = MapCodec.unit(MasterMoldRecipe::new);

	@Override
	public boolean matches(CraftingInput input, Level level) {
		return !assemble(input).isEmpty();
	}

	@Override
	public ItemStack assemble(CraftingInput input) {
		if (input.ingredientCount() != 3) return ItemStack.EMPTY;
		ItemStack imprint = ItemStack.EMPTY;
		int ingots = 0;
		for (ItemStack stack : input.items()) {
			if (stack.isEmpty()) continue;
			if (!StationRecipe.canUseIngredient(stack)) return ItemStack.EMPTY;
			if (stack.is(Items.NETHERITE_INGOT)) ingots++;
			else if (imprint.isEmpty() && MasterImprint.master(stack).filter(MasterForgePart::supported).isPresent()) imprint = stack;
			else return ItemStack.EMPTY;
		}
		if (ingots != 2 || imprint.isEmpty()) return ItemStack.EMPTY;
		ItemStack mold = new ItemStack(VeldarItems.MASTER_MOLD);
		mold.set(MasterImprint.MASTER, imprint.get(MasterImprint.MASTER));
		return mold;
	}

	@Override
	public RecipeSerializer<MasterMoldRecipe> getSerializer() {
		return CraftingStations.MASTER_MOLD_SERIALIZER;
	}
}
