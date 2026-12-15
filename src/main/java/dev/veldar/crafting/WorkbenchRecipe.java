package dev.veldar.crafting;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import org.jspecify.annotations.Nullable;

import net.minecraft.world.Container;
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

import dev.veldar.crafting.StationRecipe.Requirement;
import dev.veldar.mana.ManaRules;

record WorkbenchRecipe(List<Requirement> materials, List<Requirement> crystals, ItemStackTemplate result, int etherCenti)
		implements Recipe<WorkbenchRecipe.Input> {

	private record Data(List<Requirement> materials, Optional<List<Requirement>> crystals, Optional<List<Requirement>> oldIngredients,
			ItemStackTemplate result, int etherCenti) {
		private static final MapCodec<Data> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
			Requirement.CODEC.listOf(0, WorkbenchBlockEntity.GRID_SIZE).optionalFieldOf("materials", List.of()).forGetter(Data::materials),
			Requirement.CODEC.listOf(1, WorkbenchSockets.COUNT).optionalFieldOf("crystals").forGetter(Data::crystals),
			StationRecipe.INGREDIENTS.optionalFieldOf("ingredients").forGetter(Data::oldIngredients),
			ItemStackTemplate.CODEC.fieldOf("result").forGetter(Data::result),
			Codec.intRange(0, ManaRules.CODE_CAP * 100).fieldOf("ether_centi").forGetter(Data::etherCenti)
		).apply(instance, Data::new));

		DataResult<WorkbenchRecipe> recipe() {
			if (crystals.isPresent() && oldIngredients.isEmpty()) {
				return DataResult.success(new WorkbenchRecipe(materials, crystals.orElseThrow(), result, etherCenti));
			}
			if (oldIngredients.isPresent() && materials.isEmpty() && crystals.isEmpty()) {
				return DataResult.success(new WorkbenchRecipe(List.of(), oldIngredients.orElseThrow(), result, etherCenti));
			}
			return DataResult.error(() -> "Use crystals plus optional materials, or the legacy ingredients field by itself");
		}
	}

	static final MapCodec<WorkbenchRecipe> CODEC = Data.CODEC.flatXmap(Data::recipe, recipe ->
		DataResult.success(new Data(recipe.materials, Optional.of(recipe.crystals), Optional.empty(), recipe.result, recipe.etherCenti)));

	record Input(Container items, boolean requireCrystals) implements RecipeInput {
		@Override
		public ItemStack getItem(int slot) {
			return items.getItem(physicalSlot(slot));
		}

		@Override
		public int size() {
			return WorkbenchBlockEntity.GRID_SIZE + WorkbenchSockets.COUNT;
		}

		private static int physicalSlot(int slot) {
			return slot < WorkbenchBlockEntity.GRID_SIZE ? slot : WorkbenchBlockEntity.SOCKETS + slot - WorkbenchBlockEntity.GRID_SIZE;
		}
	}

	@Override
	public boolean matches(Input input, Level level) {
		int occupied = 0;
		for (int slot = 0; slot < WorkbenchBlockEntity.GRID_SIZE; slot++) {
			if (!input.getItem(slot).isEmpty()) occupied++;
		}
		if (materials.size() != occupied) return false;
		if (matchSection(input, 0, WorkbenchBlockEntity.GRID_SIZE, materials) == null) return false;
		if (!input.requireCrystals()) return !input.isEmpty();
		return matchCrystals(input) != null;
	}

	private int @Nullable [] matchCrystals(Input input) {
		int start = WorkbenchBlockEntity.GRID_SIZE;
		for (int slot = start; slot < input.size(); slot++) {
			ItemStack stack = input.getItem(slot);
			if (!stack.isEmpty() && !WorkbenchSockets.mayPlace(input.items(), Input.physicalSlot(slot), stack)) return null;
		}
		return matchSection(input, start, WorkbenchSockets.COUNT, crystals);
	}

	record Consumption(int[] materials, int[] crystals) {
		void apply(Input input) {
			consumeSection(input, 0, materials);
			consumeSection(input, WorkbenchBlockEntity.GRID_SIZE, crystals);
			input.items().setChanged();
		}
	}

	@Nullable Consumption consumption(Input input) {
		int[] usedMaterials = matchSection(input, 0, WorkbenchBlockEntity.GRID_SIZE, materials);
		int[] usedCrystals = matchCrystals(input);
		return usedMaterials == null || usedCrystals == null ? null : new Consumption(usedMaterials, usedCrystals);
	}

	private static void consumeSection(Input input, int offset, int[] counts) {
		for (int slot = 0; slot < counts.length; slot++) {
			if (counts[slot] > 0) input.getItem(offset + slot).shrink(counts[slot]);
		}
	}

	// Bipartite matching lets specific requirements displace broad tags without retrying every permutation.
	private static int @Nullable [] matchSection(Input input, int offset, int size, List<Requirement> requirements) {
		int[] assignments = new int[size];
		Arrays.fill(assignments, -1);
		for (int index = 0; index < requirements.size(); index++) {
			if (!assign(input, offset, requirements, assignments, new boolean[size], index)) return null;
		}
		int[] counts = new int[size];
		for (int slot = 0; slot < size; slot++) {
			if (assignments[slot] >= 0) counts[slot] = requirements.get(assignments[slot]).count();
		}
		return counts;
	}

	private static boolean assign(Input input, int offset, List<Requirement> requirements, int[] assignments,
			boolean[] tried, int index) {
		Requirement requirement = requirements.get(index);
		for (int slot = 0; slot < assignments.length; slot++) {
			if (tried[slot] || !requirement.matches(input.getItem(offset + slot))) continue;
			tried[slot] = true;
			int prior = assignments[slot];
			if (prior < 0 || assign(input, offset, requirements, assignments, tried, prior)) {
				assignments[slot] = index;
				return true;
			}
		}
		return false;
	}

	@Override
	public ItemStack assemble(Input input) {
		return result.create();
	}

	@Override
	public boolean isSpecial() {
		return true;
	}

	@Override
	public PlacementInfo placementInfo() {
		return PlacementInfo.NOT_PLACEABLE;
	}

	@Override
	public boolean showNotification() {
		return false;
	}

	@Override
	public String group() {
		return "";
	}

	@Override
	public RecipeBookCategory recipeBookCategory() {
		return RecipeBookCategories.CRAFTING_MISC;
	}

	@Override
	public RecipeSerializer<WorkbenchRecipe> getSerializer() {
		return CraftingStations.WORKBENCH_SERIALIZER;
	}

	@Override
	public RecipeType<WorkbenchRecipe> getType() {
		return CraftingStations.WORKBENCH_RECIPE;
	}
}
