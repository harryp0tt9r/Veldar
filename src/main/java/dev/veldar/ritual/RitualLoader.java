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
	private static final Map<Identifier, RitualRequirement> GIFTS = Map.of(
		Veldar.id("iron_heart"), gift(Items.BELL, 1, false),
		Veldar.id("night_hag"), gift(Items.CARVED_PUMPKIN, 1, false),
		Veldar.id("storm_petrel"), gift(Items.GOAT_HORN, 1, false),
		Veldar.id("starfall"), gift(Items.FIREWORK_STAR, 3, false),
		Veldar.id("dry_wind"), gift(Items.CRYING_OBSIDIAN, 2, false),
		Veldar.id("snake_tongue"), gift(Items.TIPPED_ARROW, 8, true),
		Veldar.id("great_serpent"), gift(Items.GOLD_INGOT, 10, false),
		Veldar.id("windfall"), gift(Items.GOLDEN_APPLE, 1, false),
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
		Map<Identifier, Identifier> seen = new HashMap<>();
		parsed.steps().forEach((file, step) -> validate(file, step, next, seen, errors));
		Set<Identifier> expected = Masters.all().stream().map(MasterDef::id).collect(java.util.stream.Collectors.toSet());
		Set<Identifier> missing = new HashSet<>(expected);
		missing.removeAll(next.keySet());
		if (!missing.isEmpty()) errors.add("ritual: отсутствуют мастера " + missing.stream().sorted().toList());
		if (!errors.isEmpty()) {
			for (String error : errors) Veldar.LOGGER.error("[Veldar] реестр обрядов: {}", error);
			MinecraftServer running = server;
			if (running != null) {
				AdminChannel.send(running, Component.literal("Ошибки данных обрядов: " + errors.size() + "; подробности в журнале"));
			}
			return new RitualReloadResult(Rituals.table(), errors, false);
		}
		RitualTable table = new RitualTable(next);
		Rituals.publish(table);
		Veldar.LOGGER.info("[Veldar] реестр обрядов: опубликовано {} ступеней 2", table.steps().size());
		return new RitualReloadResult(table, List.of(), true);
	}

	private static void validate(Identifier file, RitualStep step, Map<Identifier, RitualStep> next,
			Map<Identifier, Identifier> seen, List<String> errors) {
		if (step.step() != 2 || step.reserveGate() != 30 || step.manaPercent() != 35) {
			errors.add(file + ": требуются step=2, reserve_gate=30, mana_percent=35");
			return;
		}
		if (Masters.byId(step.master()).isEmpty()) {
			errors.add(file + ": неизвестный мастер " + step.master());
			return;
		}
		Identifier expectedFile = step.master().withPath(step.master().getPath() + "_stage_2");
		if (!file.equals(expectedFile)) {
			errors.add(file + ": ожидался файл " + expectedFile);
			return;
		}
		Identifier previous = seen.putIfAbsent(step.master(), file);
		if (previous != null) {
			errors.add(file + ": мастер уже определён в " + previous);
			return;
		}
		if (!validateShards(file, step, errors)) return;
		for (RitualRequirement requirement : List.of(step.gift(), step.alloy(), step.memory(), step.hand())) {
			if (!BuiltInRegistries.ITEM.containsKey(requirement.item())) {
				errors.add(file + ": неизвестный предмет " + requirement.item());
				return;
			}
			if (!requirement.validShape()) {
				errors.add(file + ": неверный matcher предмета " + requirement.item());
				return;
			}
		}
		RitualRequirement expectedGift = GIFTS.get(step.master());
		if (!step.gift().equals(expectedGift)) {
			errors.add(file + ": Дар требует " + expectedGift.item() + " x" + expectedGift.count()
				+ (expectedGift.poison() ? " с ядом" : ""));
			return;
		}
		boolean legacyAlloy = !step.shardsEnabled() && step.alloy().item().equals(IRON);
		if ((!step.alloy().item().equals(VELADIUM) && !legacyAlloy) || step.alloy().count() != 2) {
			errors.add(file + ": Сплав требует " + VELADIUM + " x2");
			return;
		}
		if (step.memory().equals(LEGACY_MEMORY)) {
			// Older data packs keep their other settings and use the current offering.
			step = new RitualStep(step.master(), step.step(), step.reserveGate(), step.manaPercent(),
				step.shardsEnabled(), step.shards(), step.gift(), step.alloy(), MEMORY, step.hand());
		}
		if (!step.memory().equals(MEMORY)) {
			errors.add(file + ": Память требует " + MEMORY.item() + " x" + MEMORY.count());
			return;
		}
		if (!step.hand().item().equals(BOOK) || step.hand().count() != 1 || !step.hand().signedByOwner()) {
			errors.add(file + ": Рука требует подписанную владельцем книгу");
			return;
		}
		next.put(step.master(), step);
	}

	private static boolean validateShards(Identifier file, RitualStep step, List<String> errors) {
		if (step.shards().size() != (step.shardsEnabled() ? 2 : 0)) {
			errors.add(file + ": shards_enabled=true требует два вида осколков, false — пустую цену");
			return false;
		}
		Set<Identifier> seen = new HashSet<>();
		for (RitualShardCost cost : step.shards()) {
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
			if (!allowed.contains(key)) errors.add(file + ": неизвестное поле " + path + key);
		}
		if (!path.isEmpty()) return;
		if (object.has("shards")) checkShardFields(file, object.get("shards"), errors);
		for (String key : List.of("gift", "alloy", "memory", "hand")) {
			if (object.get(key) instanceof JsonObject requirement) {
				checkFields(file, requirement, RitualRequirement.FIELDS, key + ".", errors);
			}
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
