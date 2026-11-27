package dev.veldar.rite.crucible;

import java.util.List;
import java.util.Optional;
import java.util.function.BiPredicate;
import java.util.function.Function;

import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

/** The engine's immutable view of one published ritual-table snapshot. */
public final class CrucibleRiteCatalog {
	public record Offering(int count, BiPredicate<ItemStack, String> matcher) {
		public boolean matches(ItemStack stack, String ownerName) {
			return stack.getCount() >= count && matcher.test(stack, ownerName);
		}
	}

	public record Definition(Identifier master, int reserveGate, int manaPercent, boolean shardsEnabled,
			List<Offering> offerings) {
		public Definition {
			offerings = List.copyOf(offerings);
			if (offerings.size() != 4) throw new IllegalArgumentException("stage 2 requires four offerings");
		}

		public int price(int reserve) {
			return Math.max(3, (manaPercent * reserve + 99) / 100);
		}
	}

	private static volatile Function<Identifier, Optional<Definition>> lookup = id -> Optional.empty();

	private CrucibleRiteCatalog() {
	}

	public static Optional<Definition> find(Identifier master) {
		return lookup.apply(master);
	}

	/** Integration seam for RitualLoader's immutable table; tests may install a synthetic complete table. */
	public static void bind(Function<Identifier, Optional<Definition>> definitions) {
		lookup = definitions;
	}

	public static void unbind() {
		lookup = id -> Optional.empty();
	}
}
