package dev.veldar.izbornik;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import dev.veldar.item.VeldarItems;
import dev.veldar.rite.crucible.SecondTuning;
import dev.veldar.rite.crucible.ThirdStageAdditions;

/** The book describes the built-in data. Datapacks can replace the server's ritual table. */
public final class RiteEntries {
	private static final String PREFIX = "veldar.izbornik.rite.";

	private RiteEntries() {}

	public static List<Entry> create() {
		var entries = new ArrayList<Entry>();
		entries.add(page(50, VeldarItems.CRUCIBLE, 0, -1, 2, 10, 51, 52, 74));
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

	private static Entry addition(Entry master, ThirdStageAdditions.Recipe recipe) {
		var second = SecondTuning.find(BuiltInRegistries.ITEM.getKey(master.icon())).orElseThrow();
		var definition = recipe.definition(second);
		var shard = definition.shards().getFirst();
		String key = "addition." + recipe.tuning().getPath();
		return new Entry(recipe.page(), 3, master.icon(), line(key + ".title"), List.of(
			line("stage", master.title(), definition.requiredStage()),
			line(key + ".effect"),
			line("addition.rite", definition.manaPercent()),
			line("master.shard", shard.count(), name(shard.item().toString())),
			line("master.alloy", definition.offerings().get(Direction.EAST).count(),
				VeldarItems.VELADIUM_INGOT.getDefaultInstance().getHoverName()),
			line("master.tuning_memory", VeldarItems.SENSITIVE_THREAD.getDefaultInstance().getHoverName(),
				VeldarItems.CHIME.getDefaultInstance().getHoverName()),
			line("addition.west", recipe.selector().shard().getDefaultInstance().getHoverName())
		), List.of(9), Knowledge.CRUCIBLE, master.id());
	}

	private static Entry small(int id, String file, int related) {
		var data = resource("small_crucible/" + file);
		var result = data.getAsJsonObject("result");
		Item output = item(result.get("id").getAsString());
		List<Component> lines = new ArrayList<>();
		lines.add(line("primary", name(data.get("primary").getAsString())));
		for (var offering : data.getAsJsonArray("offerings")) lines.add(line("offering", name(offering.getAsString())));
		lines.add(line("output", result.has("count") ? result.get("count").getAsInt() : 1, output.getDefaultInstance().getHoverName()));
		lines.add(line("small"));
		return new Entry(id, 3, output, line(id + ".title"), lines, List.of(related), Knowledge.CRUCIBLE, 50);
	}

	private static Entry upgrade(int id, int parent, String file, int paragraphs, Integer... links) {
		var data = resource("upgrade/" + file);
		Item master = item(data.get("master").getAsString());
		List<Component> lines = new ArrayList<>();
		lines.add(line("stage", master.getDefaultInstance().getHoverName(), data.get("required_stage").getAsInt()));
		for (int i = 0; i < paragraphs; i++) lines.add(line(id + "." + i));
		return new Entry(id, 3, id == 70 ? VeldarItems.WIDE_DIG_UPGRADE : master, line(id + ".title"),
			lines, List.of(links), Knowledge.CRUCIBLE, parent);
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
		appendPromotion("ritual/" + name + "_stage_2", "master.reserve", lines, links);
		appendPromotion("ritual/" + name + "_stage_3", "master.reserve_iii", lines, links);

		var second = SecondTuning.find(masterId).orElseThrow();
		lines.add(line("master.tuning_ii"));
		for (var shard : second.shards()) {
			lines.add(line("master.shard", shard.count(), item(shard.item().toString()).getDefaultInstance().getHoverName()));
		}
		lines.add(line("master.alloy", 1, VeldarItems.VELADIUM_INGOT.getDefaultInstance().getHoverName()));
		lines.add(line("master.tuning_memory", VeldarItems.SENSITIVE_THREAD.getDefaultInstance().getHoverName(),
			VeldarItems.CHIME.getDefaultInstance().getHoverName()));
		lines.add(line("master.tuning_effect." + name));
		links.add(9);
		links.addAll(List.of(tuning));
		return new Entry(id, 3, master, master.getDefaultInstance().getHoverName(), lines, links, Knowledge.CRUCIBLE, 51);
	}

	private static void appendPromotion(String file, String title, List<Component> lines, List<Integer> links) {
		JsonObject definition = resource(file);
		lines.add(line(title, definition.get("reserve_gate").getAsInt(), definition.get("mana_percent").getAsInt()));
		for (var shard : definition.getAsJsonArray("shards")) {
			JsonObject cost = shard.getAsJsonObject();
			String itemId = cost.get("item").getAsString();
			lines.add(line("master.shard", cost.get("count").getAsInt(), item(itemId).getDefaultInstance().getHoverName()));
			links.add(switch (itemId) {
				case "veldar:rock_crystal_shard" -> 11;
				case "veldar:morion_shard" -> 12;
				case "veldar:amber_shard" -> 13;
				case "veldar:jacinth_shard" -> 14;
				case "veldar:serpentine_shard" -> 15;
				default -> throw new IllegalStateException("Unknown ritual shard " + itemId);
			});
		}
		for (String role : List.of("gift", "alloy", "memory", "hand")) {
			JsonObject cost = definition.getAsJsonObject(role);
			if (cost.has("ominous") && cost.get("ominous").getAsBoolean()) {
				lines.add(line("master.ominous"));
			} else if (cost.has("weakness") && cost.get("weakness").getAsBoolean()) {
				lines.add(line("master.weakness"));
			} else {
				String key = cost.has("poison") && cost.get("poison").getAsBoolean() ? "poison" : role;
				lines.add(line("master." + key, cost.get("count").getAsInt(), item(cost.get("item").getAsString()).getDefaultInstance().getHoverName()));
			}
		}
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
