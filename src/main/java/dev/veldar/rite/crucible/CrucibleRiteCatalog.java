package dev.veldar.rite.crucible;

import java.util.List;
import java.util.Optional;
import java.util.function.BiPredicate;
import java.util.function.Function;

import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import dev.veldar.ritual.RitualRequirement;
import dev.veldar.ritual.RitualShardCost;
import dev.veldar.ritual.RitualStep;
import dev.veldar.ritual.Rituals;

/** The engine's immutable view of one published ritual-table snapshot. */
public final class CrucibleRiteCatalog {
	public record Offering(int count, BiPredicate<ItemStack, ServerPlayer> matcher) {
		public boolean matches(ItemStack stack, ServerPlayer owner) {
			return stack.getCount() >= count && matcher.test(stack, owner);
		}

		private static Offering of(RitualRequirement requirement) {
			return new Offering(requirement.count(), requirement::matches);
		}
	}

	public record Definition(Identifier master, int reserveGate, int manaPercent, List<RitualShardCost> shards,
			List<Offering> offerings) {
		public Definition {
			shards = List.copyOf(shards);
			offerings = List.copyOf(offerings);
			if (offerings.size() != 4) throw new IllegalArgumentException("stage 2 requires four offerings");
		}

		public int price(int reserve) {
			return Math.max(3, Math.ceilDiv(manaPercent * reserve, 100));
		}

		private static Definition of(RitualStep step) {
			return new Definition(step.master(), step.reserveGate(), step.manaPercent(),
				step.shardsEnabled() ? step.shards() : List.of(),
				List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST).stream()
					.map(step::requirement).map(Offering::of).toList());
		}
	}

	private static volatile Function<Identifier, Optional<Definition>> lookup = CrucibleRiteCatalog::published;

	private CrucibleRiteCatalog() {
	}

	public static Optional<Definition> find(Identifier master) {
		return lookup.apply(master);
	}

	private static Optional<Definition> published(Identifier master) {
		return Rituals.stage2(master).map(Definition::of);
	}

	public static void bindForTest(Function<Identifier, Optional<Definition>> definitions) {
		lookup = definitions;
	}

	public static void resetForTest() {
		lookup = CrucibleRiteCatalog::published;
	}
}
