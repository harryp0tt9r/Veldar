package dev.veldar.rite.crucible;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.crafting.Ingredient;

import dev.veldar.artifact.Artifacts;
import dev.veldar.crucible.CrucibleLayout;
import dev.veldar.master.Masters;
import dev.veldar.protect.Protection;

public record SmallCrucibleRecipe(Ingredient primary, List<Ingredient> offerings, ItemStackTemplate result, int duration,
		boolean allowExtras, boolean clockwise, Layout layout, int etherCost, int minimumReserve) {
	public SmallCrucibleRecipe(Ingredient primary, List<Ingredient> offerings, ItemStackTemplate result, int duration,
			boolean allowExtras) {
		this(primary, offerings, result, duration, allowExtras, false);
	}

	public SmallCrucibleRecipe(Ingredient primary, List<Ingredient> offerings, ItemStackTemplate result, int duration,
			boolean allowExtras, boolean clockwise) {
		this(primary, offerings, result, duration, allowExtras, clockwise, Layout.SMALL, 0, 0);
	}

	public static final int DEFAULT_DURATION = 200;

	static final Codec<SmallCrucibleRecipe> CODEC = RecordCodecBuilder.create(i -> i.group(
		Ingredient.CODEC.fieldOf("primary").forGetter(SmallCrucibleRecipe::primary),
		Ingredient.CODEC.listOf(1, 12).fieldOf("offerings").forGetter(SmallCrucibleRecipe::offerings),
		ItemStackTemplate.CODEC.fieldOf("result").forGetter(SmallCrucibleRecipe::result),
		Codec.intRange(1, Integer.MAX_VALUE).optionalFieldOf("duration", DEFAULT_DURATION).forGetter(SmallCrucibleRecipe::duration),
		Codec.BOOL.optionalFieldOf("allow_extras", false).forGetter(SmallCrucibleRecipe::allowExtras),
		Codec.BOOL.optionalFieldOf("clockwise", false).forGetter(SmallCrucibleRecipe::clockwise),
		Layout.CODEC.optionalFieldOf("layout", Layout.SMALL).forGetter(SmallCrucibleRecipe::layout),
		Codec.intRange(0, Integer.MAX_VALUE / 100).optionalFieldOf("ether_cost", 0).forGetter(SmallCrucibleRecipe::etherCost),
		Codec.intRange(0, Integer.MAX_VALUE / 100).optionalFieldOf("minimum_reserve", 0)
			.forGetter(SmallCrucibleRecipe::minimumReserve)
	).apply(i, SmallCrucibleRecipe::new));

	public enum Layout implements StringRepresentable {
		SMALL("small"), LARGE("large"), BOTH("both");

		private static final Codec<Layout> CODEC = StringRepresentable.fromEnum(Layout::values);
		private final String name;

		Layout(String name) {
			this.name = name;
		}

		@Override
		public String getSerializedName() {
			return name;
		}
	}

	public SmallCrucibleRecipe {
		offerings = List.copyOf(offerings);
		if (layout != Layout.SMALL && (allowExtras || clockwise)) {
			throw new IllegalArgumentException("Large crucible recipes require an exact unordered offering set");
		}
		if (layout != Layout.LARGE && offerings.size() > CrucibleLayout.SMALL.pedestals().size()) {
			throw new IllegalArgumentException("Recipes with more than four offerings require the large layout");
		}
	}

	public static boolean isOrdinary(ItemStack stack) {
		return !stack.isEmpty() && !Artifacts.isArtifact(stack)
			&& Masters.byId(BuiltInRegistries.ITEM.getKey(stack.getItem())).isEmpty();
	}

	public static boolean canCraftWith(ItemStack stack) {
		return isOrdinary(stack) && !Protection.needsKeeping(stack);
	}

	Optional<List<Integer>> match(ItemStack center, List<ItemStack> pedestals) {
		if (center.getCount() != 1 || !canCraftWith(center) || !primary.test(center)) return Optional.empty();
		int occupied = 0;
		for (ItemStack stack : pedestals) {
			if (!stack.isEmpty()) occupied++;
		}
		if (occupied < offerings.size() || (!allowExtras && occupied != offerings.size())) return Optional.empty();

		if (pedestals.size() == CrucibleLayout.LARGE.pedestals().size()) {
			return layout != Layout.SMALL ? matchLarge(pedestals) : Optional.empty();
		}
		if (layout == Layout.LARGE) return Optional.empty();
		if (clockwise) {
			// The four small-layout positions run clockwise. Never compact empty pedestals out of the ring.
			rotation:
			for (int start = 0; start < pedestals.size(); start++) {
				var positions = new ArrayList<Integer>(offerings.size());
				for (int i = 0; i < offerings.size(); i++) {
					int index = (start + i) % pedestals.size();
					ItemStack stack = pedestals.get(index);
					if (!offerings.get(i).test(stack) || !canCraftWith(stack)) continue rotation;
					positions.add(index);
				}
				return Optional.of(List.copyOf(positions));
			}
			return Optional.empty();
		}

		boolean[] used = new boolean[pedestals.size()];
		if (!matchOffering(0, pedestals, used)) return Optional.empty();
		List<Integer> ordered = new ArrayList<>(offerings.size());
		for (int i = 0; i < used.length; i++) {
			if (used[i]) ordered.add(i);
		}
		return Optional.of(List.copyOf(ordered));
	}

	// Find an assignment for overlapping ingredients without factorial backtracking over twelve slots.
	private Optional<List<Integer>> matchLarge(List<ItemStack> stacks) {
		int[] assigned = new int[stacks.size()];
		Arrays.fill(assigned, -1);
		for (int ingredient = 0; ingredient < offerings.size(); ingredient++) {
			if (!assignLarge(ingredient, stacks, assigned, new boolean[stacks.size()])) return Optional.empty();
		}
		List<Integer> ordered = new ArrayList<>(offerings.size());
		for (int slot = 0; slot < assigned.length; slot++) {
			if (assigned[slot] >= 0) ordered.add(slot);
		}
		return Optional.of(List.copyOf(ordered));
	}

	private boolean assignLarge(int ingredient, List<ItemStack> stacks, int[] assigned, boolean[] visited) {
		for (int slot = 0; slot < stacks.size(); slot++) {
			ItemStack stack = stacks.get(slot);
			if (visited[slot] || !offerings.get(ingredient).test(stack) || !canCraftWith(stack)) continue;
			visited[slot] = true;
			if (assigned[slot] == -1 || assignLarge(assigned[slot], stacks, assigned, visited)) {
				assigned[slot] = ingredient;
				return true;
			}
		}
		return false;
	}

	// Overlapping tags can require reassigning an earlier ingredient to a different pedestal.
	private boolean matchOffering(int ingredientIndex, List<ItemStack> stacks, boolean[] used) {
		if (ingredientIndex == offerings.size()) return true;
		Ingredient ingredient = offerings.get(ingredientIndex);
		for (int i = 0; i < stacks.size(); i++) {
			if (used[i] || !ingredient.test(stacks.get(i)) || !canCraftWith(stacks.get(i))) continue;
			used[i] = true;
			if (matchOffering(ingredientIndex + 1, stacks, used)) return true;
			used[i] = false;
		}
		return false;
	}
}
