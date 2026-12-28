package dev.veldar.izbornik;

import java.util.Arrays;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.util.ARGB;
import net.minecraft.world.entity.raid.Raid;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.Items;
import org.jspecify.annotations.Nullable;

import dev.veldar.crafting.StationCrystalColors;
import dev.veldar.client.ClientMana;
import dev.veldar.crystal.CrystalKind;
import dev.veldar.crucible.CrucibleLayout;
import dev.veldar.item.VeldarItems;
import dev.veldar.izbornik.Diagram.Cell;

/** Coordinates are local to the paper, including while it turns. */
final class RecipePage {
	private static final int INK = 0xff51331d, GOLD = 0xffa57538, BLUE = 0xff27677a;
	private static final int PAPER = 0xffead1a1, PALE = 0xffffe9b9;
	private static final int CX = 289;
	private static final List<Integer> SOCKET_COLORS = Arrays.stream(CrystalKind.values())
		.map(kind -> StationCrystalColors.of(kind.shard().getDefaultInstance())).toList();
	private static final List<Direction> CLOCKWISE = List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST);
	private final GuiGraphicsExtractor g;
	private final Font font;
	private final int mouseX, mouseY, cycle;
	private @Nullable Component tooltip;

	RecipePage(GuiGraphicsExtractor g, Font font, int mouseX, int mouseY, int ticks) {
		this.g = g;
		this.font = font;
		this.mouseX = mouseX;
		this.mouseY = mouseY;
		this.cycle = ticks / 36;
	}

	@Nullable Component draw(Diagram diagram) {
		if (diagram instanceof Diagram.Grid grid) grid(grid);
		else if (diagram instanceof Diagram.Rite rite) rite(rite);
		else if (diagram instanceof Diagram.Crucible crucible) crucible(crucible);
		return tooltip;
	}

	private void grid(Diagram.Grid recipe) {
		boolean magic = recipe.station() == Diagram.Station.MAGIC;
		boolean foundry = recipe.station() == Diagram.Station.FOUNDRY;
		result(recipe.result(), CX, 77);
		int step = magic ? 18 : 21;
		int left = magic ? 224 : CX - step;
		for (int i = 0; i < recipe.inputs().size(); i++) {
			int x = left + i % 3 * step;
			int y = (magic ? 108 : 104) + i / 3 * step;
			slot(x, y, step / 2, GOLD, PAPER);
			item(recipe.inputs().get(i), x, y, 16);
		}
		if (foundry) {
			slot(CX, 137, 10, GOLD, PAPER);
			item(new Cell(List.of(Items.COAL, Items.CHARCOAL), 1, label("fuel")), CX, 137, 16);
			g.fill(CX - 1, 117, CX + 1, 124, 0xffb76028);
		}
		if (magic) sockets(recipe.sockets());
	}

	private void sockets(List<Cell> ingredients) {
		// The colours suggest a layout. The workbench accepts each shard in any free socket.
		Cell[] cells = new Cell[SOCKET_COLORS.size()];
		Arrays.fill(cells, Cell.EMPTY);
		for (Cell cell : ingredients) {
			int index = SOCKET_COLORS.indexOf(StationCrystalColors.of(stack(cell)));
			if (index < 0 || cells[index] != Cell.EMPTY) index = Arrays.asList(cells).indexOf(Cell.EMPTY);
			if (index >= 0) cells[index] = cell;
		}
		for (int i = 0; i < cells.length; i++) {
			int offset = i - 2;
			// Match the arch in WorkbenchMenu, including the wider gap around the top socket.
			int x = 321 + (Math.abs(offset) == 2 ? 18 : 22) * offset, y = 108 + offset * offset * 7;
			Cell cell = cells[i];
			int color = 0xff000000 | (cell == Cell.EMPTY ? SOCKET_COLORS.get(i) : StationCrystalColors.of(stack(cell)));
			slot(x, y, 9, ARGB.srgbLerp(.4f, color, 0xff201c28), ARGB.srgbLerp(.35f, color, PALE));
			if (cell == Cell.EMPTY && hover(x, y, 9)) tooltip = Component.translatable("menu.veldar.izbornik.craft.free_socket");
			item(cell, x, y, 16);
		}
	}

	private void result(Cell cell, int x, int y) {
		for (int sign : new int[]{-1, 1}) {
			int edge = x + sign * 43;
			g.fill(Math.min(edge, x), y, Math.max(edge, x), y + 1, GOLD);
			g.fill(edge - 2, y - 1, edge + 3, y + 2, GOLD);
			g.fill(edge - 1, y - 2, edge + 2, y + 3, GOLD);
		}
		slot(x, y, 12, BLUE, PALE);
		item(cell, x, y, 18);
	}

	private void rite(Diagram.Rite recipe) {
		boolean small = recipe.small();
		int cy = small ? 145 : 130;
		if (small) result(recipe.result(), CX, 77);
		else {
			slot(216, 68, 4, BLUE, 0xffd4d6ba);
			slot(300, 68, 4, GOLD, PAPER);
			text(label("near"), 223, 64, BLUE);
			text(label("far"), 307, 64, INK);
			if (recipe.manaPercent() > 0) {
				text(label("ether"), 326, 166, INK);
				text(Component.literal(recipe.manaPercent() + "%"), 326, 181, BLUE);
			}
			if (!recipe.reserve().isEmpty()) {
				text(label("stock"), 212, 166, INK);
				for (int i = 0; i < recipe.reserve().size(); i++) item(recipe.reserve().get(i), 220 + 18 * i, 186, 16);
			}
		}
		// Four curved arrows mark the reading order, independent of the player's facing.
		for (Direction dir : CLOCKWISE) {
			int dx = dir.getStepX(), dy = dir.getStepZ();

			int distance = small ? 34 : 37;
			int x = CX + dx * distance, y = cy + dy * distance;
			pedestal(x, y, recipe.offerings().getOrDefault(dir, Cell.EMPTY), small ? null : "active");
			arc(dx, dy, cy, small ? distance : 30);
		}
		slot(CX, cy, 12, GOLD, PALE);
		item(recipe.center(), CX, cy - 3, 16);
		icon(new Cell(VeldarItems.CRUCIBLE, 1), CX, cy + 8, 12);
	}

	private void crucible(Diagram.Crucible recipe) {
		boolean hasResult = recipe.result().count() > 0;
		boolean hasStock = !recipe.stock().isEmpty();
		boolean promotion = !hasResult && recipe.etherCost() > 0;
		int diagramX = hasResult ? CX - 14 : hasStock ? CX + 14 : CX;
		int cy = 119;
		int step = recipe.layout() == CrucibleLayout.LARGE ? 16 : 23;
		for (var offset : recipe.layout().pedestals()) {
			int x = diagramX + step * offset.getX(), y = cy + step * offset.getZ();
			Cell cell = recipe.offerings().getOrDefault(offset, Cell.EMPTY);
			cruciblePedestal(x, y, cell);
		}
		for (var offset : recipe.layout().corners()) {
			int x = diagramX + step * offset.getX(), y = cy + step * offset.getZ();
			slot(x, y, 9, GOLD, PAPER);
			item(new Cell(VeldarItems.CRUCIBLE_STABILIZER, 1), x, y, 14);
			if (hover(x, y, 9)) tooltip = label("optional_corner");
		}
		slot(diagramX, cy, 14, GOLD, PALE);
		icon(new Cell(VeldarItems.CRUCIBLE, 1), diagramX, cy + 8, 12);
		item(recipe.center(), diagramX, cy - 4, 17);
		int resultX = CX + 68;
		if (hasResult) {
			Component resultLabel = label("result");
			text(resultLabel, resultX - font.width(resultLabel) / 2, 97, INK);
			slot(resultX, 116, 9, BLUE, PALE);
			item(recipe.result(), resultX, 116, 15);
		}
		if (hasStock) {
			int stockX = CX - 64;
			Component stockLabel = label("stock");
			text(stockLabel, stockX - font.width(stockLabel) / 2, 87, INK);
			for (int i = 0; i < recipe.stock().size(); i++) item(recipe.stock().get(i), stockX, 106 + 20 * i, 16);
		}
		if (recipe.manaPercent() > 0) {
			var cost = Component.translatable("veldar.izbornik.rite.diagram.ether_percent", recipe.manaPercent());
			text(cost, CX - font.width(cost) / 2, 185, INK);
		} else if (recipe.etherCost() > 0 || recipe.minimumReserve() > 0) {
			var cost = Component.translatable("veldar.izbornik.rite.diagram.ether_units", recipe.etherCost(), recipe.minimumReserve());
			text(cost, CX - font.width(cost) / 2, promotion ? 179 : 185, INK);
		}
		ClientMana.View mana = ClientMana.get();
		if (promotion && mana != null) {
			var current = Component.translatable("veldar.izbornik.rite.diagram.current_ether", mana.units(), mana.maxUnits());
			text(current, CX - font.width(current) / 2, 191, BLUE);
		}
	}

	private void arc(int dx, int dy, int cy, int radius) {
		// A dotted quarter circle between consecutive pedestals, leaving their frames clear.
		for (int degree = 28; degree <= 62; degree += 8) {
			double angle = Math.toRadians(degree);
			int a = (int) Math.round(radius * Math.cos(angle));
			int b = (int) Math.round(radius * Math.sin(angle));
			int x = CX + dx * a - dy * b, y = cy + dy * a + dx * b;
			g.fill(x - 1, y - 1, x + 1, y + 1, GOLD);
			if (degree == 60) {
				for (int i = 1; i <= 3; i++) {
					int u = x + dx * i, v = y + dy * i;
					g.fill(u - 1, v - 1, u + 1, v + 1, GOLD);
					u = x + dy * i;
					v = y - dx * i;
					g.fill(u - 1, v - 1, u + 1, v + 1, GOLD);
				}
			}
		}
	}

	private void cruciblePedestal(int x, int y, Cell cell) {
		boolean occupied = cell.count() > 0;
		int radius = 7;
		slot(x, y, radius, occupied ? BLUE : 0xffc6a575, occupied ? 0xffd4d6ba : PAPER);
		icon(new Cell(VeldarItems.PEDESTAL, 1), x, occupied ? y + 5 : y, 9);
		if (hover(x, y, radius)) tooltip = label(occupied ? "used_pedestal" : "empty_pedestal");
		if (occupied) item(cell, x, y - 3, 13);
	}

	private void pedestal(int x, int y, Cell cell, @Nullable String status) {
		boolean occupied = cell.count() > 0;
		int radius = occupied ? 10 : 9;
		slot(x, y, radius, occupied ? BLUE : GOLD, occupied ? 0xffd4d6ba : PAPER);
		icon(new Cell(VeldarItems.PEDESTAL, 1), x, occupied ? y + 5 : y, 10);
		if (status != null && hover(x, y, radius)) tooltip = label(status);
		if (occupied) item(cell, x, y - 3, 14);
	}

	private void slot(int x, int y, int r, int border, int fill) {
		g.fill(x - r + 1, y - r, x + r - 1, y + r, border);
		g.fill(x - r, y - r + 1, x + r, y + r - 1, border);
		g.fill(x - r + 1, y - r + 1, x + r - 1, y + r - 1, fill);
		g.fill(x - r + 2, y - r + 2, x + r - 2, y - r + 3, 0x55805a2f);
	}

	private boolean hover(int x, int y, int radius) {
		return mouseX >= x - radius && mouseX < x + radius && mouseY >= y - radius && mouseY < y + radius;
	}

	private void item(Cell cell, int x, int y, int size) {
		if (cell.count() == 0) return;
		if (hover(x, y, size / 2 + 1)) {
			tooltip = cell.hint();
			g.fill(x - 9, y - 9, x + 9, y + 9, 0x70ffffff);
		}
		icon(cell, x, y, size);
		if (cell.count() > 1) {
			String number = Integer.toString(cell.count());
			g.text(font, number, x + size / 2 - font.width(number), y + size / 2 - 8, 0xffffffff, true);
		}
	}

	private void icon(Cell cell, int x, int y, int size) {
		var stack = stack(cell);
		g.pose().pushMatrix().translate(x, y).scale(size / 16f);
		g.item(stack, -8, -8);
		g.pose().popMatrix();
	}

	private ItemStack stack(Cell cell) {
		var item = cell.choices().get(cycle % cell.choices().size());
		var cost = cell.requirement();
		if (cost != null) {
			if (cost.weakness()) return PotionContents.createItemStack(item, Potions.WEAKNESS);
			if (cost.poison()) return PotionContents.createItemStack(item, Potions.POISON);
			var level = Minecraft.getInstance().level;
			if (cost.ominous() && level != null) {
				return Raid.getOminousBannerInstance(level.registryAccess().lookupOrThrow(Registries.BANNER_PATTERN));
			}
		}
		return item.getDefaultInstance();
	}

	private static Component label(String key) {
		return Component.translatable("veldar.izbornik.rite.diagram." + key);
	}

	private void text(Component text, int x, int y, int color) {
		g.text(font, text, x, y, color, false);
	}
}
