package dev.veldar.izbornik;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import dev.veldar.crystal.CrystalKind;
import dev.veldar.crucible.CrucibleLayout;
import dev.veldar.item.Svetets;
import dev.veldar.item.VeldarItems;
import dev.veldar.izbornik.Diagram.Cell;
import dev.veldar.rite.crucible.CrucibleRiteCatalog.Definition;
import dev.veldar.rite.crucible.CrucibleRiteService;
import dev.veldar.rite.crucible.SecondTuning;
import dev.veldar.rite.crucible.ThirdStageAdditions;
import dev.veldar.ritual.RitualRequirement;
import dev.veldar.ritual.RitualStep;

/** The book describes the built-in data. Datapacks can replace the server's ritual table. */
public final class RiteEntries {
	private static final String PREFIX = "veldar.izbornik.rite.";

	private RiteEntries() {}

	public static List<Entry> create() {
		var entries = new ArrayList<Entry>();
		entries.add(crucible());
		entries.add(page(51, VeldarItems.PEDESTAL, Knowledge.CRUCIBLE, 50, 6, 52, 60));
		entries.add(page(52, Items.CAMPFIRE, 0, 50, 1, 53, 54, 55, 56, 57));
		entries.add(page(53, Items.CAMPFIRE, 0, 52, 2, 54));
		entries.add(page(54, Items.WATER_BUCKET, 0, 53, 2, 9, 30, 55));
		entries.add(page(55, Items.SCULK_CATALYST, 0, 54, 2, 9, 12, 58));
		entries.add(page(58, Items.CANDLE, 0, 55, 3, 37, 11, 12, 13, 14, 15));
		entries.add(page(56, Items.SOUL_CAMPFIRE, 0, 52, 1));
		entries.add(page(57, Items.RESPAWN_ANCHOR, 0, 52, 1));
		entries.add(master(60, "iron_heart"));
		entries.add(master(61, "great_serpent", 71));
		entries.add(master(62, "snake_tongue", 72));
		entries.add(master(63, "earth_rumble", 70));
		entries.add(master(64, "lodestar", 73));
		entries.add(master(65, "dry_wind"));
		entries.add(master(66, "night_hag"));
		entries.add(master(67, "starfall"));
		entries.add(master(68, "storm_petrel"));
		entries.add(master(69, "windfall"));
		entries.add(upgrade(70, 63, "earth_rumble/wide_dig", 2, 74));
		entries.add(upgrade(71, 61, "great_serpent/tunnel", 3, 9, 15));
		entries.add(upgrade(72, 62, "snake_tongue/adder_second_snake", 3, 9, 14));
		entries.add(upgrade(73, 64, "lodestar/lodestar_anchor", 3, 9, 11));
		entries.add(small(74, "wide_dig_upgrade", 70));
		entries.add(small(75, "polished_deepslate", 6));
		var additions = new ArrayList<Entry>();
		for (Entry master : entries) {
			if (master.id() < 60 || master.id() > 69) continue;
			var masterId = BuiltInRegistries.ITEM.getKey(master.icon());
			for (var recipe : ThirdStageAdditions.recipes(masterId)) {
				additions.add(addition(master, recipe));
			}
		}
		additions.sort(Comparator.comparingInt(Entry::id));
		entries.addAll(additions);
		return List.copyOf(entries);
	}

	private static Entry crucible() {
		var data = resource("small_crucible/crucible_stabilizer");
		var center = new Cell(Arrays.stream(Svetets.values()).<Item>map(Svetets::item).toList(), 1, line("diagram.any_svetets"));
		var result = new Cell(item(data.getAsJsonObject("result").get("id").getAsString()), 1);
		var costs = data.getAsJsonArray("offerings");
		var first = new Cell(item(costs.get(0).getAsString()), 1);
		var second = new Cell(item(costs.get(1).getAsString()), 1);
		var smallOfferings = oppositeOfferings(CrucibleLayout.SMALL, first, second);
		var largeOfferings = oppositeOfferings(CrucibleLayout.LARGE, first, second);
		int ether = data.get("ether_cost").getAsInt();
		int reserve = data.get("minimum_reserve").getAsInt();
		var small = new Diagram.Crucible(line("diagram.small"), CrucibleLayout.SMALL, center, smallOfferings, ether, reserve,
			result, List.of());
		var large = new Diagram.Crucible(line("diagram.large"), CrucibleLayout.LARGE, center, largeOfferings, ether, reserve,
			result, List.of(line("diagram.stabilizers"), line("diagram.run"), line("diagram.symmetry"), line("diagram.return_shards")));
		var masters = java.util.stream.Stream.of(VeldarItems.IRON_HEART, VeldarItems.NIGHT_HAG, VeldarItems.STORM_PETREL,
			VeldarItems.STARFALL, VeldarItems.DRY_WIND, VeldarItems.SNAKE_TONGUE, VeldarItems.GREAT_SERPENT,
			VeldarItems.WINDFALL, VeldarItems.EARTH_RUMBLE, VeldarItems.LODESTAR)
			.filter(master -> master.getDefaultInstance().isDamageableItem()).toList();
		var damaged = new Cell(masters, 1, line("diagram.repair_item"));
		var repairOfferings = oppositeOfferings(CrucibleLayout.LARGE, new Cell(VeldarItems.VELADIUM_INGOT, 1),
			new Cell(Items.DIAMOND, 1));
		var repair = new Diagram.Crucible(line("diagram.repair"), CrucibleLayout.LARGE, damaged, repairOfferings,
			CrucibleRiteService.REPAIR_ETHER_COST, 0, Cell.EMPTY, List.of(line("diagram.repair_use"), line("diagram.repair_result")));
		return new Entry(50, 3, VeldarItems.CRUCIBLE, line("50.title"), List.of(line("50.0"), line("50.1")),
			List.of(10, 51, 52, 74), 0, -1, List.of(CraftEntries.pedestal(), small, large, repair, ward()));
	}

	private static Diagram.Crucible ward() {
		var data = resource("small_crucible/ward");
		var center = new Cell(item(data.get("primary").getAsString()), 1);
		var result = new Cell(item(data.getAsJsonObject("result").get("id").getAsString()), 1);
		var costs = data.getAsJsonArray("offerings");
		var positions = CrucibleLayout.LARGE.pedestals();
		// Show the crystals and ingots in opposite pairs, with the Tear on a free flank.
		int[] order = {1, 4, 7, 10, 0, 3, 6, 9, 2, 5, 8, 11};
		var offerings = new HashMap<BlockPos, Cell>();
		for (int i = 0; i < costs.size(); i++) {
			offerings.put(positions.get(order[i]), new Cell(item(costs.get(i).getAsString()), 1));
		}
		int ether = data.get("ether_cost").getAsInt();
		int reserve = data.get("minimum_reserve").getAsInt();
		return new Diagram.Crucible(line("diagram.ward"), CrucibleLayout.LARGE, center, offerings, ether, reserve,
			result, List.of(line("diagram.ward_use"), line("diagram.symmetry")));
	}

	private static Map<BlockPos, Cell> oppositeOfferings(CrucibleLayout layout, Cell first, Cell second) {
		var positions = layout.pedestals();
		int middle = positions.size() / 8;
		return Map.of(positions.get(middle), first, positions.get(middle + positions.size() / 2), second);
	}

	private static Entry addition(Entry master, ThirdStageAdditions.Recipe recipe) {
		var masterId = BuiltInRegistries.ITEM.getKey(master.icon());
		var second = SecondTuning.find(masterId).orElseThrow();
		var definition = recipe.definition(second);
		var shard = SecondTuning.shard(masterId);
		var selector = line("addition.west", recipe.selector().shard().getDefaultInstance().getHoverName());
		String key = "addition." + recipe.tuning().getPath();
		var notes = List.of(line("stage", master.title(), definition.requiredStage()),
			line(key + ".effect"), line("addition.rite", definition.manaPercent()));
		var lines = new ArrayList<>(notes);
		lines.addAll(List.of(
			shardPrice(definition, shard),
			line("master.alloy", definition.offerings().get(Direction.EAST).count(),
				VeldarItems.VELADIUM_INGOT.getDefaultInstance().getHoverName()),
			line("master.tuning_memory", VeldarItems.SENSITIVE_THREAD.getDefaultInstance().getHoverName(),
				VeldarItems.CHIME.getDefaultInstance().getHoverName()),
			selector
		));
		var selectorCell = new Cell(List.of(recipe.selector().shard()), definition.offerings().get(Direction.WEST).count(), selector);
		var diagram = tuning(master.icon(), definition, shard, selectorCell, line(key + ".title"), notes);
		return new Entry(recipe.page(), 3, master.icon(), line(key + ".title"), lines,
			List.of(9), Knowledge.CRUCIBLE, master.id(), List.of(diagram));
	}

	private static Diagram tuning(Item master, Definition definition, CrystalKind shard, Cell selector,
			Component title, List<Component> notes) {
		var costs = definition.offerings();
		var memory = new Cell(List.of(VeldarItems.SENSITIVE_THREAD, VeldarItems.CHIME),
			costs.get(Direction.SOUTH).count(), line("diagram.honing_memory_item",
				VeldarItems.SENSITIVE_THREAD.getDefaultInstance().getHoverName(), VeldarItems.CHIME.getDefaultInstance().getHoverName()));
		var shards = new Cell(shard.shard(), costs.get(Direction.NORTH).count());
		var instructions = new ArrayList<>(notes);
		instructions.add(line("diagram.honing_placement"));
		instructions.add(line("diagram.honing_memory"));
		instructions.add(line("diagram.honing_risk"));
		return new Diagram.Crucible(title, CrucibleLayout.LARGE, new Cell(master, 1),
			separateOfferings(List.of(new Cell(VeldarItems.VELADIUM_INGOT, costs.get(Direction.EAST).count()), memory, shards, selector)),
			0, 0, Cell.EMPTY, instructions, definition.manaPercent());
	}

	private static Component shardPrice(Definition definition, CrystalKind shard) {
		return line("master.shard", definition.offerings().get(Direction.NORTH).count(),
			shard.shard().getDefaultInstance().getHoverName());
	}

	private static Entry small(int id, String file, int related) {
		var data = resource("small_crucible/" + file);
		var result = data.getAsJsonObject("result");
		Item output = item(result.get("id").getAsString());
		List<Component> lines = new ArrayList<>();
		lines.add(line("primary", name(data.get("primary").getAsString())));
		var offerings = new EnumMap<Direction, Cell>(Direction.class);
		var positions = List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST);
		for (var offering : data.getAsJsonArray("offerings")) {
			offerings.put(positions.get(offerings.size()), new Cell(item(offering.getAsString()), 1));
			lines.add(line("offering", name(offering.getAsString())));
		}
		var product = new Cell(output, result.has("count") ? result.get("count").getAsInt() : 1);
		lines.add(line("output", product.count(), product.hint()));
		lines.add(line("small"));
		var diagram = new Diagram.Rite(line("diagram.small"), true, new Cell(item(data.get("primary").getAsString()), 1),
			offerings, 0, product, List.of(line("small")));
		return new Entry(id, 3, output, line(id + ".title"), lines, List.of(related), Knowledge.CRUCIBLE, 50, List.of(diagram));
	}

	private static Entry upgrade(int id, int parent, String file, int paragraphs, Integer... links) {
		var data = resource("upgrade/" + file);
		Item master = item(data.get("master").getAsString());
		List<Component> lines = new ArrayList<>();
		lines.add(line("stage", master.getDefaultInstance().getHoverName(), data.get("required_stage").getAsInt()));
		for (int i = 0; i < paragraphs; i++) lines.add(line(id + "." + i));
		var tuning = Objects.requireNonNull(CrucibleRiteService.tuningFor(master.getDefaultInstance()));
		var gift = new Cell(tuning.offering(), 1);
		var shardCost = tuning.pattern().get(Direction.NORTH);
		Diagram diagram;
		if (shardCost == null) {
			diagram = new Diagram.Rite(line(id + ".title"), false, new Cell(master, 1),
				Map.of(Direction.EAST, gift), 0, Cell.EMPTY, lines);
		} else {
			diagram = new Diagram.Crucible(line(id + ".title"), CrucibleLayout.LARGE, new Cell(master, 1),
				separateOfferings(List.of(new Cell(Objects.requireNonNull(tuning.crystal()).shard(), shardCost.count()), gift)), 0, 0, Cell.EMPTY, lines);
		}
		return new Entry(id, 3, id == 70 ? VeldarItems.WIDE_DIG_UPGRADE : master, line(id + ".title"),
			lines, List.of(links), Knowledge.CRUCIBLE, parent, List.of(diagram));
	}

	private static Component name(String id) {
		return item(id).getDefaultInstance().getHoverName();
	}

	private static Entry page(int id, Item icon, int requires, int parent, int paragraphs, Integer... links) {
		List<Component> lines = new ArrayList<>();
		for (int index = 0; index < paragraphs; index++) {
			lines.add(line(id + "." + index));
		}
		return new Entry(id, 3, icon, line(id + ".title"), lines, List.of(links), requires, parent);
	}

	private static Entry master(int id, String name, Integer... tuning) {
		Identifier masterId = Identifier.parse("veldar:" + name);
		Item master = item(masterId.toString());
		List<Component> lines = new ArrayList<>();
		List<Integer> links = new ArrayList<>();
		List<Diagram> diagrams = new ArrayList<>();
		diagrams.add(promotion("ritual/" + name + "_stage_2", "master.reserve", lines));
		diagrams.add(promotion("ritual/" + name + "_stage_3", "master.reserve_iii", lines));
		var second = SecondTuning.find(masterId).orElseThrow();
		var instruction = line("master.tuning_ii");
		lines.add(instruction);
		var shard = SecondTuning.shard(masterId);
		lines.add(shardPrice(second, shard));
		lines.add(line("master.alloy", second.offerings().get(Direction.EAST).count(),
			VeldarItems.VELADIUM_INGOT.getDefaultInstance().getHoverName()));
		lines.add(line("master.tuning_memory", VeldarItems.SENSITIVE_THREAD.getDefaultInstance().getHoverName(),
			VeldarItems.CHIME.getDefaultInstance().getHoverName()));
		var effect = line("master.tuning_effect." + name);
		lines.add(effect);
		diagrams.add(tuning(master, second, shard, Cell.EMPTY, line("diagram.tuning"), List.of(instruction, effect)));
		links.add(9);
		links.addAll(List.of(tuning));
		return new Entry(id, 3, master, master.getDefaultInstance().getHoverName(), lines, links, Knowledge.CRUCIBLE, 51, diagrams);
	}

	private static Diagram promotion(String file, String title, List<Component> lines) {
		var definition = RitualStep.CODEC.parse(JsonOps.INSTANCE, resource(file)).getOrThrow();
		var notes = new ArrayList<Component>();
		var offerings = new ArrayList<Cell>();
		var instruction = line(title, definition.reserveGate(), definition.etherCost());
		notes.add(instruction);
		notes.add(line("diagram.promotion_placement"));
		notes.add(line("diagram.rebuild"));
		lines.add(instruction);
		var roles = List.of("gift", "alloy", "memory", "hand");
		var requirements = definition.requirements();
		for (int i = 0; i < requirements.size(); i++) {
			String role = roles.get(i);
			var cost = requirements.get(i);
			Item ingredient = item(cost.item().toString());
			Component total = promotionHint(role, cost, ingredient);
			lines.add(total);
			notes.add(total);
			var unit = cost.single();
			offerings.add(new Cell(List.of(ingredient), cost.count(), promotionHint(role, unit, ingredient), unit));
		}
		int step = definition.step();
		return new Diagram.Crucible(line("diagram.promotion", step - 1, step), CrucibleLayout.LARGE,
			new Cell(item(definition.master().toString()), 1), separateOfferings(offerings), definition.etherCost(),
			definition.reserveGate(), Cell.EMPTY, notes);
	}

	private static Component promotionHint(String role, RitualRequirement cost, Item ingredient) {
		if (cost.ominous()) return line("master.ominous");
		if (cost.weakness()) return line("master.weakness");
		if (cost.poison()) return cost.count() == 1 ? line("master.poison_single") : line("master.poison", cost.count());
		return line("master." + role, cost.count(), ingredient.getDefaultInstance().getHoverName());
	}

	/** Place repeated items in opposite pairs before putting the remaining singles on the ring. */
	private static Map<BlockPos, Cell> separateOfferings(List<Cell> offerings) {
		var ring = CrucibleLayout.LARGE.pedestals();
		var pairs = List.of(1, 4, 0, 2, 3, 5);
		var cells = new HashMap<BlockPos, Cell>();
		var singles = new ArrayList<Cell>();
		int pair = 0;
		int half = ring.size() / 2;
		for (Cell cell : offerings) {
			var unit = new Cell(cell.choices(), 1, cell.hint(), cell.requirement());
			for (int i = 0; i < cell.count() / 2; i++) {
				int index = pairs.get(pair++);
				cells.put(ring.get(index), unit);
				cells.put(ring.get(index + half), unit);
			}
			if (cell.count() % 2 != 0) singles.add(unit);
		}
		for (int i = 0; i < singles.size(); i++) {
			int index = pairs.get(pair + i / 2) + (i % 2) * half;
			cells.put(ring.get(index), singles.get(i));
		}
		return cells;
	}

	private static Item item(String id) {
		return BuiltInRegistries.ITEM.get(Identifier.parse(id)).orElseThrow().value();
	}

	private static JsonObject resource(String name) {
		String path = "/data/veldar/" + name + ".json";
		var stream = RiteEntries.class.getResourceAsStream(path);
		if (stream == null) throw new IllegalStateException("Missing built-in ritual " + path);
		try (var reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
			return JsonParser.parseReader(reader).getAsJsonObject();
		} catch (IOException e) {
			throw new IllegalStateException("Unable to read built-in ritual " + path, e);
		}
	}

	private static Component line(String key, Object... arguments) {
		return Component.translatable(PREFIX + key, arguments);
	}
}
