package dev.veldar.ritual;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

import org.jspecify.annotations.Nullable;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.JsonOps;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.item.Items;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.resource.v1.DataResourceLoader;

import dev.veldar.Veldar;
import dev.veldar.crystal.CrystalKind;
import dev.veldar.master.MasterDef;
import dev.veldar.master.Masters;
import dev.veldar.text.AdminChannel;

public final class RitualLoader extends SimplePreparableReloadListener<RitualLoader.Parsed> {
	public static final Identifier ID = Veldar.id("rituals");
	private static final FileToIdConverter FILES = FileToIdConverter.json("ritual");
	private static final Identifier VELADIUM = Veldar.id("veladium_ingot");
	private static final Identifier IRON = BuiltInRegistries.ITEM.getKey(Items.IRON_INGOT);
	private static final RitualRequirement LEGACY_MEMORY = gift(Items.ROTTEN_FLESH, 6, false);
	private static final RitualRequirement MEMORY = new RitualRequirement(Veldar.id("risen_ash"), 2, false, false);
	private static final Identifier BOOK = BuiltInRegistries.ITEM.getKey(Items.WRITTEN_BOOK);
	private static final RitualRequirement TEAR = new RitualRequirement(Veldar.id("tear"), 1, false, false);
	private static final Set<String> LEGACY_FIELDS = Set.of("reserve_gate", "mana_percent");
	private static final Map<Identifier, RitualRequirement> THIRD_GIFTS = Map.of(
		Veldar.id("iron_heart"), gift(Items.TOTEM_OF_UNDYING, 1, false),
		Veldar.id("night_hag"), gift(Items.ECHO_SHARD, 2, false),
		Veldar.id("storm_petrel"), gift(Items.SADDLE, 1, false),
		Veldar.id("starfall"), gift(Items.SHULKER_SHELL, 2, false),
		Veldar.id("dry_wind"), gift(Items.WITHER_SKELETON_SKULL, 1, false),
		Veldar.id("snake_tongue"), new RitualRequirement(Identifier.withDefaultNamespace("white_banner"), 1, false, false, false, true),
		Veldar.id("great_serpent"), gift(Items.ANCIENT_DEBRIS, 1, false),
		Veldar.id("windfall"), new RitualRequirement(Identifier.withDefaultNamespace("splash_potion"), 1, false, false, true, false),
		Veldar.id("earth_rumble"), gift(Items.SCULK_CATALYST, 1, false),
		Veldar.id("lodestar"), gift(Items.ENDER_EYE, 3, false)
	);
	private static final Map<Identifier, RitualRequirement> GIFTS = Map.of(
		Veldar.id("iron_heart"), gift(Items.BELL, 1, false),
		Veldar.id("night_hag"), gift(Items.CARVED_PUMPKIN, 1, false),
		Veldar.id("storm_petrel"), gift(Items.GOAT_HORN, 1, false),
		Veldar.id("starfall"), gift(Items.FIREWORK_STAR, 3, false),
		Veldar.id("dry_wind"), gift(Items.CRYING_OBSIDIAN, 2, false),
		Veldar.id("snake_tongue"), gift(Items.TIPPED_ARROW, 6, true),
		Veldar.id("great_serpent"), gift(Items.GOLD_INGOT, 6, false),
		Veldar.id("windfall"), gift(Items.GOLDEN_APPLE, 1, false),
		Veldar.id("earth_rumble"), gift(Items.ROTTEN_FLESH, 6, false),
		Veldar.id("lodestar"), gift(Items.AMETHYST_SHARD, 6, false)
	);
	private static final Map<Identifier, RitualRequirement> LEGACY_GIFTS = Map.of(
		Veldar.id("snake_tongue"), gift(Items.TIPPED_ARROW, 8, true),
		Veldar.id("great_serpent"), gift(Items.GOLD_INGOT, 10, false),
		Veldar.id("earth_rumble"), gift(Items.ROTTEN_FLESH, 16, false),
		Veldar.id("lodestar"), gift(Items.AMETHYST_SHARD, 16, false)
	);
	private static volatile @Nullable MinecraftServer server;

	private final HolderLookup.Provider registries;

	private RitualLoader(HolderLookup.Provider registries) {
		this.registries = registries;
	}

	public static void register() {
		DataResourceLoader.get().registerReloadListener(ID, RitualLoader::new);
		ServerLifecycleEvents.SERVER_STARTING.register(started -> server = started);
		ServerLifecycleEvents.SERVER_STOPPED.register(stopped -> {
			server = null;
			Rituals.stopped();
		});
	}

	@Override
	protected Parsed prepare(ResourceManager manager, ProfilerFiller profiler) {
		return read(manager, registries);
	}

	@Override
	protected void apply(Parsed parsed, ResourceManager manager, ProfilerFiller profiler) {
		publish(parsed);
	}

	public static RitualReloadResult reloadFrom(ResourceManager manager, HolderLookup.Provider registries) {
		return publish(read(manager, registries));
	}

	public static Parsed read(ResourceManager manager, HolderLookup.Provider registries) {
		DynamicOps<JsonElement> ops = registries.createSerializationContext(JsonOps.INSTANCE);
		Map<Identifier, RitualStep> steps = new TreeMap<>(java.util.Comparator.comparing(Identifier::toString));
		List<String> errors = new ArrayList<>();
		FILES.listMatchingResources(manager).forEach((file, resource) -> {
			Identifier id = FILES.fileToId(file);
			try (BufferedReader reader = resource.openAsReader()) {
				JsonElement json = JsonParser.parseReader(reader);
				if (json instanceof JsonObject object) checkFields(file, object, RitualStep.FIELDS, "", errors);
				DataResult<RitualStep> decoded = RitualStep.CODEC.parse(ops, json);
				Optional<RitualStep> step = decoded.result();
				if (decoded.error().isEmpty() && step.isPresent()) {
					checkLegacyPrice(file, json.getAsJsonObject(), step.orElseThrow(), errors);
					steps.put(id, step.orElseThrow());
				} else {
					errors.add(file + ": " + decoded.error().orElseThrow().message());
				}
			} catch (IOException | RuntimeException e) {
				errors.add(file + ": " + e.getMessage());
			}
		});
		return new Parsed(steps, errors);
	}

	private static RitualReloadResult publish(Parsed parsed) {
		List<String> errors = new ArrayList<>(parsed.errors());
		Map<Identifier, RitualStep> next = new HashMap<>();
		Map<Identifier, RitualStep> third = new HashMap<>();
		parsed.steps().forEach((file, step) -> validate(file, step, step.step() == 3 ? third : next, errors));
		Set<Identifier> expected = Masters.all().stream().map(MasterDef::id).collect(java.util.stream.Collectors.toSet());
		Set<Identifier> missing = new HashSet<>(expected);
		missing.removeAll(next.keySet());
		if (!missing.isEmpty()) errors.add("ritual: отсутствуют мастера " + missing.stream().sorted().toList());
		missing = new HashSet<>(expected);
		missing.removeAll(third.keySet());
		if (!missing.isEmpty()) errors.add("ritual: отсутствует ступень 3 для " + missing.stream().sorted().toList());
		if (!errors.isEmpty()) {
			for (String error : errors) Veldar.LOGGER.error("[Veldar] реестр обрядов: {}", error);
			MinecraftServer running = server;
			if (running != null) {
				AdminChannel.send(running, Component.literal("Ошибки данных обрядов: " + errors.size() + "; подробности в журнале"));
			}
			return new RitualReloadResult(Rituals.table(), errors, false);
		}
		RitualTable table = new RitualTable(next, third);
		Rituals.publish(table);
		Veldar.LOGGER.info("[Veldar] реестр обрядов: опубликовано {} обрядов II и {} обрядов III", table.steps().size(), table.thirdSteps().size());
		return new RitualReloadResult(table, List.of(), true);
	}

	private static void validate(Identifier file, RitualStep step, Map<Identifier, RitualStep> next,
			List<String> errors) {
		boolean third = step.step() == 3;
		if (Masters.byId(step.master()).isEmpty()) {
			errors.add(file + ": неизвестный мастер " + step.master());
			return;
		}
		Identifier expectedFile = step.master().withPath(step.master().getPath() + "_stage_" + step.step());
		if (!file.equals(expectedFile)) {
			errors.add(file + ": ожидался файл " + expectedFile);
			return;
		}
		if (!validateShards(file, step, errors)) return;
		for (RitualRequirement requirement : step.requirements()) {
			if (!BuiltInRegistries.ITEM.containsKey(requirement.item())) {
				errors.add(file + ": неизвестный предмет " + requirement.item());
				return;
			}
			if (!requirement.validShape()) {
				errors.add(file + ": неверный matcher предмета " + requirement.item());
				return;
			}
		}
		RitualRequirement expectedGift = (third ? THIRD_GIFTS : GIFTS).get(step.master());
		if (!step.gift().equals(expectedGift) && (third || !step.gift().equals(LEGACY_GIFTS.get(step.master())))) {
			errors.add(file + ": Дар требует " + expectedGift.item() + " x" + expectedGift.count()
				+ (expectedGift.poison() ? " с ядом" : ""));
			return;
		}
		boolean legacyAlloy = !third && !step.shardsEnabled() && step.alloy().item().equals(IRON);
		if ((!step.alloy().item().equals(VELADIUM) && !legacyAlloy) || step.alloy().count() != (third ? 4 : 2)) {
			errors.add(file + ": Сплав требует " + VELADIUM + (third ? " x4" : " x2"));
			return;
		}
		RitualRequirement expectedMemory = third ? TEAR : MEMORY;
		RitualRequirement memory = step.memory();
		if (!third && step.memory().equals(LEGACY_MEMORY)) {
			// Older data packs keep their other settings and use the current offering.
			memory = MEMORY;
		}
		if (!memory.equals(expectedMemory)) {
			errors.add(file + ": Память требует " + expectedMemory.item() + " x" + expectedMemory.count());
			return;
		}
		if (!step.hand().item().equals(BOOK) || step.hand().count() != 1 || !step.hand().signedByOwner()) {
			errors.add(file + ": Рука требует подписанную владельцем книгу");
			return;
		}
		next.put(step.master(), new RitualStep(step.master(), step.step(), false, List.of(),
			expectedGift, step.alloy(), memory, step.hand()));
	}

	private static boolean validateShards(Identifier file, RitualStep step, List<String> errors) {
		boolean third = step.step() == 3;
		if (step.shards().size() != (step.shardsEnabled() ? (third ? 3 : 2) : 0)) {
			errors.add(file + ": неверное число видов осколков");
			return false;
		}
		Set<Identifier> seen = new HashSet<>();
		for (RitualShardCost cost : step.shards()) {
			if (third && cost.count() != 12) {
				errors.add(file + ": ступень 3 требует по 12 осколков каждого вида");
				return false;
			}
			var item = BuiltInRegistries.ITEM.get(cost.item());
			if (item.isEmpty() || !CrystalKind.isShard(item.orElseThrow().value())) {
				errors.add(file + ": неизвестный вид осколка " + cost.item());
				return false;
			}
			if (!seen.add(cost.item())) {
				errors.add(file + ": повтор вида осколка " + cost.item());
				return false;
			}
		}
		return true;
	}

	private static RitualRequirement gift(net.minecraft.world.item.Item item, int count, boolean poison) {
		return new RitualRequirement(BuiltInRegistries.ITEM.getKey(item), count, false, poison);
	}

	private static void checkFields(Identifier file, JsonObject object, Set<String> allowed, String path, List<String> errors) {
		for (String key : object.keySet()) {
			if (!allowed.contains(key) && !(path.isEmpty() && LEGACY_FIELDS.contains(key))) {
				errors.add(file + ": неизвестное поле " + path + key);
			}
		}
		if (!path.isEmpty()) return;
		if (object.has("shards")) checkShardFields(file, object.get("shards"), errors);
		for (String key : List.of("gift", "alloy", "memory", "hand")) {
			if (object.get(key) instanceof JsonObject requirement) {
				checkFields(file, requirement, RitualRequirement.FIELDS, key + ".", errors);
			}
		}
	}

	private static void checkLegacyPrice(Identifier file, JsonObject object, RitualStep step, List<String> errors) {
		if (!object.has("reserve_gate") && !object.has("mana_percent")) return;
		JsonElement gate = object.get("reserve_gate");
		JsonElement percent = object.get("mana_percent");
		if (!isInteger(gate) || gate.getAsInt() != step.reserveGate()
			|| !isInteger(percent) || percent.getAsInt() != (step.step() == 3 ? 50 : 35)) {
			errors.add(file + ": неверные исторические значения reserve_gate и mana_percent");
		}
	}

	private static void checkShardFields(Identifier file, JsonElement value, List<String> errors) {
		if (!(value instanceof JsonArray shards)) {
			errors.add(file + ": shards должен быть массивом");
			return;
		}
		for (int i = 0; i < shards.size(); i++) {
			if (!(shards.get(i) instanceof JsonObject shard)) continue;
			String path = "shards[" + i + "].";
			checkFields(file, shard, RitualShardCost.FIELDS, path, errors);
			if (!isInteger(shard.get("count"))) {
				errors.add(file + ": " + path + "count должен быть целым числом");
			}
		}
	}

	private static boolean isInteger(@Nullable JsonElement value) {
		if (!(value instanceof JsonPrimitive number) || !number.isNumber()) return false;
		try {
			number.getAsBigDecimal().intValueExact();
			return true;
		} catch (ArithmeticException ignored) {
			return false;
		}
	}

	public record Parsed(Map<Identifier, RitualStep> steps, List<String> errors) {
		public Parsed {
			steps = Map.copyOf(steps);
			errors = List.copyOf(errors);
		}
	}
}
