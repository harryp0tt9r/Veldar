package dev.veldar.izbornik;

import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import dev.veldar.crucible.CrucibleLayout;
import dev.veldar.ritual.RitualRequirement;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

/** Built-in recipes are resolved once, independently of the player's current language and screen. */
public sealed interface Diagram {
	Component title();
	List<Component> notes();

	record Cell(List<Item> choices, int count, Component hint, @Nullable RitualRequirement requirement) {
		public static final Cell EMPTY = new Cell(List.of(Items.AIR), 0, Component.empty());

		public Cell {
			choices = List.copyOf(choices);
			if (choices.isEmpty()) throw new IllegalArgumentException("No items for " + hint);
		}

		public Cell(List<Item> choices, int count, Component hint) {
			this(choices, count, hint, null);
		}

		public Cell(Item item, int count) {
			this(List.of(item), count, item.getDefaultInstance().getHoverName());
		}
	}

	enum Station { TABLE, MAGIC, FOUNDRY }

	record Grid(Component title, Station station, List<Cell> inputs, List<Cell> sockets, Cell result,
			List<Component> notes) implements Diagram {
		public Grid {
			inputs = List.copyOf(inputs);
			sockets = List.copyOf(sockets);
			notes = List.copyOf(notes);
		}
	}

	record Rite(Component title, boolean small, Cell center, Map<Direction, Cell> offerings,
			List<Cell> reserve, int manaPercent, Cell result, List<Component> notes) implements Diagram {
		public Rite {
			offerings = Map.copyOf(offerings);
			reserve = List.copyOf(reserve);
			notes = List.copyOf(notes);
		}
	}
	record Crucible(Component title, CrucibleLayout layout, Cell center, Map<BlockPos, Cell> offerings,
			List<Cell> stock, int etherCost, int minimumReserve, Cell result, List<Component> notes,
			int manaPercent) implements Diagram {
		public Crucible(Component title, CrucibleLayout layout, Cell center, Map<BlockPos, Cell> offerings,
				List<Cell> stock, int etherCost, int minimumReserve, Cell result, List<Component> notes) {
			this(title, layout, center, offerings, stock, etherCost, minimumReserve, result, notes, 0);
		}

		public Crucible {
			offerings = Map.copyOf(offerings);
			stock = List.copyOf(stock);
			notes = List.copyOf(notes);
		}
	}

}
