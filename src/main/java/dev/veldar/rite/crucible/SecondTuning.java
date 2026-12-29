package dev.veldar.rite.crucible;

import java.util.Map;
import java.util.Optional;

import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;

import dev.veldar.Veldar;
import dev.veldar.crystal.CrystalKind;
import dev.veldar.item.VeldarItems;
import dev.veldar.rite.crucible.CrucibleRiteCatalog.Definition;
import dev.veldar.rite.crucible.CrucibleRiteCatalog.Offering;

/** The second honing rite available to each master at stage III. */
public final class SecondTuning {
	private static final Offering ALLOY = new Offering(1, (stack, owner) -> stack.is(VeldarItems.VELADIUM_INGOT));
	private static final Offering MEMORY = new Offering(4,
		(stack, owner) -> stack.is(VeldarItems.SENSITIVE_THREAD) || stack.is(VeldarItems.CHIME));

	private record Recipe(Identifier tuning, CrystalKind shard) {}

	private static final Map<Identifier, Recipe> RECIPES = Map.of(
		Veldar.id("iron_heart"), recipe("surety_health_cost", CrystalKind.MORION),
		Veldar.id("night_hag"), recipe("candle_thread_reach", CrystalKind.MORION),
		Veldar.id("storm_petrel"), recipe("relay_ally_duration", CrystalKind.AMBER),
		Veldar.id("starfall"), recipe("star_road_second_link", CrystalKind.MORION),
		Veldar.id("dry_wind"), recipe("census_radius", CrystalKind.JACINTH),
		Veldar.id("snake_tongue"), recipe("atonement_radius", CrystalKind.SERPENTINE),
		Veldar.id("great_serpent"), recipe("bindweed_valuable_ores", CrystalKind.AMBER),
		Veldar.id("windfall"), recipe("once_human_return_health", CrystalKind.AMBER),
		Veldar.id("earth_rumble"), recipe("radunitsa_absorb", CrystalKind.MORION),
		Veldar.id("lodestar"), recipe("flare_gather_reach", CrystalKind.SERPENTINE));

	private SecondTuning() {
	}

	private static Recipe recipe(String id, CrystalKind shard) {
		return new Recipe(Veldar.id(id), shard);
	}

	public static CrystalKind shard(Identifier master) {
		var recipe = RECIPES.get(master);
		if (recipe == null) throw new IllegalArgumentException("No second honing for " + master);
		return recipe.shard();
	}

	public static Optional<Definition> find(Identifier master) {
		return Optional.ofNullable(RECIPES.get(master)).map(recipe -> new Definition(master, 3, 0, 20,
			Map.of(Direction.NORTH, new Offering(6, (stack, owner) -> stack.is(recipe.shard().shard())),
				Direction.EAST, ALLOY, Direction.SOUTH, MEMORY),
			recipe.tuning()));
	}
}
