package dev.veldar.crafting;

import java.util.List;

import com.mojang.datafixers.util.Either;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import org.jspecify.annotations.Nullable;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.crafting.PlacementInfo;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeBookCategories;
import net.minecraft.world.item.crafting.RecipeBookCategory;
import net.minecraft.world.item.crafting.RecipeInput;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;

import dev.veldar.mana.ManaRules;
import dev.veldar.protect.Protection;

interface StationRecipe extends Recipe<StationRecipe.Input> {
	int INPUTS = 3;

	record Input(Container container, int offset) implements RecipeInput {
		Input(Container container) {
			this(container, 0);
		}

		@Override
		public ItemStack getItem(int slot) {
			return container.getItem(offset + slot);
		}

		@Override
		public int size() {
			return INPUTS;
		}
	}

	record Requirement(Either<TagKey<Item>, Holder<Item>> ingredient, int count) {
		// Resolve item tags against each stack, so a datapack can supply the tag later and an absent tag matches nothing.
		private static final Codec<Requirement> CODEC = RecordCodecBuilder.create(instance -> instance.group(
			Codec.either(TagKey.hashedCodec(Registries.ITEM), Item.CODEC).fieldOf("ingredient").forGetter(Requirement::ingredient),
			Codec.intRange(1, 99).optionalFieldOf("count", 1).forGetter(Requirement::count)
		).apply(instance, Requirement::new));

		boolean matches(ItemStack stack) {
			return stack.getCount() >= count && canUseIngredient(stack)
				&& ingredient.map(stack::is, stack::is);
		}
	}

	Codec<List<Requirement>> INGREDIENTS = Requirement.CODEC.listOf(1, INPUTS);

	record Foundry(List<Requirement> ingredients, ItemStackTemplate result, int cookTicks) implements StationRecipe {
		static final MapCodec<Foundry> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
			INGREDIENTS.fieldOf("ingredients").forGetter(Foundry::ingredients),
			ItemStackTemplate.CODEC.fieldOf("result").forGetter(Foundry::result),
			Codec.intRange(1, 32_767).fieldOf("cook_ticks").forGetter(Foundry::cookTicks)
		).apply(instance, Foundry::new));

		@Override
		public RecipeSerializer<Foundry> getSerializer() {
			return CraftingStations.FOUNDRY_SERIALIZER;
		}

		@Override
		public RecipeType<Foundry> getType() {
			return CraftingStations.FOUNDRY_RECIPE;
		}
	}

	record Workbench(List<Requirement> ingredients, ItemStackTemplate result, int etherCenti) implements StationRecipe {
		static final MapCodec<Workbench> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
			INGREDIENTS.fieldOf("ingredients").forGetter(Workbench::ingredients),
			ItemStackTemplate.CODEC.fieldOf("result").forGetter(Workbench::result),
			Codec.intRange(0, ManaRules.CODE_CAP * 100).fieldOf("ether_centi").forGetter(Workbench::etherCenti)
		).apply(instance, Workbench::new));

		@Override
		public RecipeSerializer<Workbench> getSerializer() {
			return CraftingStations.WORKBENCH_SERIALIZER;
		}

		@Override
		public RecipeType<Workbench> getType() {
			return CraftingStations.WORKBENCH_RECIPE;
		}
	}

	List<Requirement> ingredients();

	ItemStackTemplate result();

	static boolean canUseIngredient(ItemStack stack) {
		return isOrdinary(stack) && stack.getItem().getCraftingRemainder() == null;
	}

	static boolean isOrdinary(ItemStack stack) {
		return !Protection.isArtifact(stack) && !Protection.needsKeeping(stack);
	}

	@Override
	default boolean matches(Input input, Level level) {
		return match(input) != null;
	}

	default int @Nullable [] match(Input input) {
		int occupied = 0;
		for (int slot = 0; slot < INPUTS; slot++) {
			if (!input.getItem(slot).isEmpty()) occupied++;
		}
		if (occupied != ingredients().size()) return null;

		int[] used = new int[INPUTS];
		return assign(input, used, 0) ? used : null;
	}

	// Overlapping tags may require giving a slot to a later ingredient. Each ingredient uses one distinct slot.
	private boolean assign(Input input, int[] used, int index) {
		if (index == ingredients().size()) return true;
		Requirement requirement = ingredients().get(index);
		for (int slot = 0; slot < INPUTS; slot++) {
			if (used[slot] != 0 || !requirement.matches(input.getItem(slot))) continue;
			used[slot] = requirement.count();
			if (assign(input, used, index + 1)) return true;
			used[slot] = 0;
		}
		return false;
	}

	static void consume(Input input, int[] counts) {
		for (int slot = 0; slot < INPUTS; slot++) {
			if (counts[slot] > 0) input.getItem(slot).shrink(counts[slot]);
		}
	}

	static boolean canAdd(ItemStack current, ItemStack result, int slotLimit) {
		return !result.isEmpty() && isOrdinary(result) && (current.isEmpty() || ItemStack.isSameItemSameComponents(current, result))
			&& result.getCount() <= Math.min(result.getMaxStackSize(), slotLimit) - current.getCount();
	}

	@Override
	default ItemStack assemble(Input input) {
		return result().create();
	}

	@Override
	default boolean isSpecial() {
		return true;
	}

	@Override
	default PlacementInfo placementInfo() {
		return PlacementInfo.NOT_PLACEABLE;
	}

	@Override
	default boolean showNotification() {
		return false;
	}

	@Override
	default String group() {
		return "";
	}

	@Override
	default RecipeBookCategory recipeBookCategory() {
		return RecipeBookCategories.CRAFTING_MISC;
	}
}
