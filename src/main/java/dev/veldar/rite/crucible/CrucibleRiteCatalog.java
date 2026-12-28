package dev.veldar.rite.crucible;

import java.util.List;
import java.util.Map;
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

	public record Definition(Identifier master, int requiredStage, int reserveGate, int etherCost, int manaPercent,
			List<RitualShardCost> shards, Map<Direction, Offering> offerings, @org.jspecify.annotations.Nullable Identifier tuning) {
		public Definition {
			shards = List.copyOf(shards);
			offerings = Map.copyOf(offerings);
		}
		public Definition(Identifier master, int reserveGate, int etherCost, List<RitualShardCost> shards,
				List<Offering> offerings) {
			this(master, 1, reserveGate, etherCost, 0, shards, Map.of(
				Direction.NORTH, offerings.get(0), Direction.EAST, offerings.get(1),
				Direction.SOUTH, offerings.get(2), Direction.WEST, offerings.get(3)), null);
		}

		Definition(Identifier master, int requiredStage, int reserveGate, int manaPercent,
				List<RitualShardCost> shards, Map<Direction, Offering> offerings, Identifier tuning) {
			this(master, requiredStage, reserveGate, 0, manaPercent, shards, offerings, tuning);
		}

		public int price(int reserve) {
			return tuning == null ? etherCost : Math.ceilDiv(manaPercent * reserve, 100);
		}

		private static Definition of(RitualStep step) {
			return new Definition(step.master(), step.step() - 1, step.reserveGate(), step.etherCost(), 0,
				step.shardsEnabled() ? step.shards() : List.of(), Map.of(
					Direction.NORTH, Offering.of(step.gift()), Direction.EAST, Offering.of(step.alloy()),
					Direction.SOUTH, Offering.of(step.memory()), Direction.WEST, Offering.of(step.hand())), null);
		}
	}

	private static volatile Function<Identifier, Optional<Definition>> lookup = CrucibleRiteCatalog::published;

	private CrucibleRiteCatalog() {
	}

	public static Optional<Definition> find(Identifier master, int stage) {
		return switch (stage) {
			case 1 -> lookup.apply(master);
			case 2 -> Rituals.table().stage3(master).map(Definition::of);
			default -> Optional.empty();
		};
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
