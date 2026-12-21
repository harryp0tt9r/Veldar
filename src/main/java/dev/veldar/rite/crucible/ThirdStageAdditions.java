package dev.veldar.rite.crucible;

import java.util.List;
import java.util.Map;

import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

import dev.veldar.Veldar;
import dev.veldar.crystal.CrystalKind;
import dev.veldar.data.MasterEntry;
import dev.veldar.item.VeldarItems;
import dev.veldar.rite.crucible.CrucibleRiteCatalog.Definition;
import dev.veldar.rite.crucible.CrucibleRiteCatalog.Offering;
import dev.veldar.ritual.RitualShardCost;
import dev.veldar.upgrade.Upgrades;

/** Optional III nodes. The west offering selects the node and is part of its price. */
public final class ThirdStageAdditions {
	private static final Identifier RUMBLE = Veldar.id("earth_rumble");
	private static final Identifier GUARD = Veldar.id("radunitsa_guard");
	private static final Identifier ABSORB = Veldar.id("radunitsa_absorb");
	private static final Offering ALLOY = new Offering(2, (stack, owner) -> stack.is(VeldarItems.VELADIUM_INGOT));
	public static final int SHARDS = 8;
	public static final int MANA_PERCENT = 25;

	public record Recipe(int page, Identifier tuning, CrystalKind selector) {
		public boolean selects(ItemStack stack) {
			return stack.is(selector.shard());
		}

		public Definition definition(Definition second) {
			var shard = second.shards().getFirst();
			return new Definition(second.master(), 3, 0, MANA_PERCENT,
				List.of(new RitualShardCost(shard.item(), SHARDS)), Map.of(
					Direction.EAST, ALLOY,
					Direction.SOUTH, second.offerings().get(Direction.SOUTH),
					Direction.WEST, new Offering(1, (stack, owner) -> selects(stack))), tuning);
		}
	}

	private static final Map<Identifier, List<Recipe>> RECIPES = Map.of(
		RUMBLE, List.of(recipe(76, "radunitsa_guard", CrystalKind.MORION)),
		Veldar.id("snake_tongue"), List.of(
			recipe(77, "atonement_offhand", CrystalKind.ROCK_CRYSTAL),
			recipe(78, "atonement_pass_through", CrystalKind.MORION)),
		Veldar.id("starfall"), List.of(
			recipe(79, "star_road_bounce", CrystalKind.SERPENTINE),
			recipe(80, "star_road_timed_pins", CrystalKind.AMBER)),
		Veldar.id("windfall"), List.of(
			recipe(81, "once_human_apples", CrystalKind.AMBER),
			recipe(82, "once_human_combat_souls", CrystalKind.MORION),
			recipe(83, "once_human_mercy_reserve", CrystalKind.ROCK_CRYSTAL)));

	private ThirdStageAdditions() {}

	private static Recipe recipe(int page, String tuning, CrystalKind selector) {
		return new Recipe(page, Veldar.id(tuning), selector);
	}

	public static List<Recipe> recipes(Identifier master) {
		return RECIPES.getOrDefault(master, List.of());
	}

	static boolean allows(Identifier master, Identifier tuning, MasterEntry entry) {
		return !RUMBLE.equals(master) || !ABSORB.equals(tuning)
			|| Upgrades.table().hasTuning(master, entry, GUARD);
	}
}
