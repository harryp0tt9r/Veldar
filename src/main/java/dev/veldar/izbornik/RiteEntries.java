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

import dev.veldar.crucible.CrucibleLayout;
import dev.veldar.item.Svetets;
import dev.veldar.item.VeldarItems;
import dev.veldar.izbornik.Diagram.Cell;
import dev.veldar.rite.crucible.CrucibleRiteCatalog.Definition;
import dev.veldar.rite.crucible.CrucibleRiteService;
import dev.veldar.rite.crucible.SecondTuning;
import dev.veldar.rite.crucible.ThirdStageAdditions;
import dev.veldar.ritual.RitualShardCost;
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
		var offerings = Map.of(new BlockPos(0, 0, -2), new Cell(item(costs.get(0).getAsString()), 1),
			new BlockPos(0, 0, 2), new Cell(item(costs.get(1).getAsString()), 1));
		int ether = data.get("ether_cost").getAsInt();
		int reserve = data.get("minimum_reserve").getAsInt();
		var small = new Diagram.Crucible(line("diagram.small"), CrucibleLayout.SMALL, center, offerings, List.of(), ether, reserve,
			result, List.of());
		var large = new Diagram.Crucible(line("diagram.large"), CrucibleLayout.LARGE, center, offerings, List.of(), ether, reserve,
			result, List.of(line("diagram.run"), line("diagram.symmetry"), line("diagram.corners")));
		return new Entry(50, 3, VeldarItems.CRUCIBLE, line("50.title"), List.of(line("50.0"), line("50.1")),
			List.of(10, 51, 52, 74), 0, -1, List.of(CraftEntries.pedestal(), small, large));
	}

	private static Entry addition(Entry master, ThirdStageAdditions.Recipe recipe) {
		var second = SecondTuning.find(BuiltInRegistries.ITEM.getKey(master.icon())).orElseThrow();
		var definition = recipe.definition(second);
		var shard = definition.shards().getFirst();
		String key = "addition." + recipe.tuning().getPath();
		var notes = List.of(line("stage", master.title(), definition.requiredStage()),
			line(key + ".effect"), line("addition.rite", definition.manaPercent()));
		var lines = new ArrayList<>(notes);
		lines.addAll(List.of(
			line("master.shard", shard.count(), name(shard.item().toString())),
			line("master.alloy", definition.offerings().get(Direction.EAST).count(),
				VeldarItems.VELADIUM_INGOT.getDefaultInstance().getHoverName()),
			line("master.tuning_memory", VeldarItems.SENSITIVE_THREAD.getDefaultInstance().getHoverName(),
				VeldarItems.CHIME.getDefaultInstance().getHoverName()),
			line("addition.west", recipe.selector().shard().getDefaultInstance().getHoverName())
		));
		var diagram = tuning(master.icon(), definition, new Cell(recipe.selector().shard(), 1), line(key + ".title"), notes);
		return new Entry(recipe.page(), 3, master.icon(), line(key + ".title"), lines,
			List.of(9), Knowledge.CRUCIBLE, master.id(), List.of(diagram));
	}

	private static Diagram tuning(Item master, Definition definition, Cell west, Component title, List<Component> notes) {
		var costs = definition.offerings();
		var south = new Cell(List.of(VeldarItems.SENSITIVE_THREAD, VeldarItems.CHIME), costs.get(Direction.SOUTH).count(),
			line("master.tuning_memory", VeldarItems.SENSITIVE_THREAD.getDefaultInstance().getHoverName(),
				VeldarItems.CHIME.getDefaultInstance().getHoverName()));
		var reserve = definition.shards().stream().map(c -> new Cell(item(c.item().toString()), c.count())).toList();
		return new Diagram.Rite(title, false, new Cell(master, 1), Map.of(
			Direction.EAST, new Cell(VeldarItems.VELADIUM_INGOT, costs.get(Direction.EAST).count()),
			Direction.SOUTH, south, Direction.WEST, west), reserve, definition.manaPercent(), Cell.EMPTY, notes);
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
			offerings, List.of(), 0, product, List.of(line("small")));
		return new Entry(id, 3, output, line(id + ".title"), lines, List.of(related), Knowledge.CRUCIBLE, 50, List.of(diagram));
	}

	private static Entry upgrade(int id, int parent, String file, int paragraphs, Integer... links) {
		var data = resource("upgrade/" + file);
		Item master = item(data.get("master").getAsString());
		List<Component> lines = new ArrayList<>();
		lines.add(line("stage", master.getDefaultInstance().getHoverName(), data.get("required_stage").getAsInt()));
		for (int i = 0; i < paragraphs; i++) lines.add(line(id + "." + i));
		var tuning = Objects.requireNonNull(CrucibleRiteService.tuningFor(master.getDefaultInstance()));
		var offerings = new EnumMap<Direction, Cell>(Direction.class);
		offerings.put(Direction.EAST, new Cell(tuning.offering(), 1));
		for (var cost : tuning.stockCost()) offerings.put(Direction.NORTH, new Cell(item(cost.item().toString()), cost.count()));
		var diagram = new Diagram.Rite(line(id + ".title"), false, new Cell(master, 1), offerings, List.of(), 0, Cell.EMPTY, lines);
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
		diagrams.add(promotion("ritual/" + name + "_stage_2", "master.reserve", lines, links));
		diagrams.add(promotion("ritual/" + name + "_stage_3", "master.reserve_iii", lines, links));
		var second = SecondTuning.find(masterId).orElseThrow();
		var instruction = line("master.tuning_ii");
		lines.add(instruction);
		for (var shard : second.shards()) {
			lines.add(line("master.shard", shard.count(), item(shard.item().toString()).getDefaultInstance().getHoverName()));
		}
		lines.add(line("master.alloy", 1, VeldarItems.VELADIUM_INGOT.getDefaultInstance().getHoverName()));
		lines.add(line("master.tuning_memory", VeldarItems.SENSITIVE_THREAD.getDefaultInstance().getHoverName(),
			VeldarItems.CHIME.getDefaultInstance().getHoverName()));
		var effect = line("master.tuning_effect." + name);
		lines.add(effect);
		diagrams.add(tuning(master, second, Cell.EMPTY, line("diagram.tuning"), List.of(instruction, effect)));
		links.add(9);
		links.addAll(List.of(tuning));
		return new Entry(id, 3, master, master.getDefaultInstance().getHoverName(), lines, links, Knowledge.CRUCIBLE, 51, diagrams);
	}

	private static Diagram promotion(String file, String title, List<Component> lines, List<Integer> links) {
		var definition = RitualStep.CODEC.parse(JsonOps.INSTANCE, resource(file)).getOrThrow();
		var notes = new ArrayList<Component>();
		var stock = new ArrayList<Cell>();
		var offerings = new HashMap<BlockPos, Cell>();
		var instruction = line(title, definition.reserveGate(), definition.etherCost());
		notes.add(instruction);
		notes.add(line("diagram.promotion_placement"));
		lines.add(instruction);
		List<RitualShardCost> shards = definition.shardsEnabled() ? definition.shards() : List.of();
		for (var cost : shards) {
			String itemId = cost.item().toString();
			lines.add(line("master.shard", cost.count(), name(itemId)));
			stock.add(new Cell(item(itemId), cost.count()));
			links.add(switch (itemId) {
				case "veldar:rock_crystal_shard" -> 11;
				case "veldar:morion_shard" -> 12;
				case "veldar:amber_shard" -> 13;
				case "veldar:jacinth_shard" -> 14;
				case "veldar:serpentine_shard" -> 15;
				default -> throw new IllegalStateException("Unknown ritual shard " + itemId);
			});
		}
		// The drawing shows two opposite pairs as an example of a balanced placement.
		var positions = CrucibleLayout.SMALL.pedestals();
		var roles = List.of("gift", "alloy", "memory", "hand");
		var requirements = definition.requirements();
		for (int i = 0; i < requirements.size(); i++) {
			String role = roles.get(i);
			var cost = requirements.get(i);
			Item ingredient = item(cost.item().toString());
			Component hint;
			if (cost.ominous()) hint = line("master.ominous");
			else if (cost.weakness()) hint = line("master.weakness");
			else if (cost.poison()) hint = line("master.poison", cost.count());
			else hint = line("master." + role, cost.count(), ingredient.getDefaultInstance().getHoverName());
			lines.add(hint);
			if (cost.signedByOwner() || cost.ominous() || cost.weakness() || cost.poison()) notes.add(hint);
			offerings.put(positions.get(i), new Cell(List.of(ingredient), cost.count(), hint, cost));
		}
		int step = definition.step();
		return new Diagram.Crucible(line("diagram.promotion", step - 1, step), CrucibleLayout.LARGE,
			new Cell(item(definition.master().toString()), 1), offerings, stock, definition.etherCost(),
			definition.reserveGate(), Cell.EMPTY, notes);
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
