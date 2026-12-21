package dev.veldar.rite.crucible;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.crafting.Ingredient;

import dev.veldar.artifact.Artifacts;
import dev.veldar.master.Masters;
import dev.veldar.protect.Protection;

public record SmallCrucibleRecipe(Ingredient primary, List<Ingredient> offerings, ItemStackTemplate result, int duration,
		boolean allowExtras, boolean clockwise) {
	public SmallCrucibleRecipe(Ingredient primary, List<Ingredient> offerings, ItemStackTemplate result, int duration,
			boolean allowExtras) {
		this(primary, offerings, result, duration, allowExtras, false);
	}

	public static final int DEFAULT_DURATION = 200;

	static final Codec<SmallCrucibleRecipe> CODEC = RecordCodecBuilder.create(i -> i.group(
		Ingredient.CODEC.fieldOf("primary").forGetter(SmallCrucibleRecipe::primary),
		Ingredient.CODEC.listOf(1, 4).fieldOf("offerings").forGetter(SmallCrucibleRecipe::offerings),
		ItemStackTemplate.CODEC.fieldOf("result").forGetter(SmallCrucibleRecipe::result),
		Codec.intRange(1, Integer.MAX_VALUE).optionalFieldOf("duration", DEFAULT_DURATION).forGetter(SmallCrucibleRecipe::duration),
		Codec.BOOL.optionalFieldOf("allow_extras", false).forGetter(SmallCrucibleRecipe::allowExtras),
		Codec.BOOL.optionalFieldOf("clockwise", false).forGetter(SmallCrucibleRecipe::clockwise)
	).apply(i, SmallCrucibleRecipe::new));

	public SmallCrucibleRecipe {
		offerings = List.copyOf(offerings);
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

		if (clockwise) {
			// OFFSETS runs clockwise. Never compact empty pedestals out of the ring.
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
