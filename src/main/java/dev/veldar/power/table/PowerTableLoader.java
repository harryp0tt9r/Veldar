package dev.veldar.power.table;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.JsonOps;

import net.minecraft.core.HolderLookup;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.resource.v1.DataResourceLoader;

import dev.veldar.Veldar;
import dev.veldar.master.MasterDef;
import dev.veldar.master.Masters;
import dev.veldar.net.VeldarNetworking;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerDef;
import dev.veldar.power.PowerEffects;
import dev.veldar.power.PowerGrant;
import dev.veldar.power.table.PowerTableValidator.Level;
import dev.veldar.power.table.PowerTableValidator.Problem;
import dev.veldar.text.AdminChannel;
import dev.veldar.text.Texts;

/**
 * The one reload listener of the power table (0.2.1): reads data/&lt;namespace&gt;/veldar/power/&lt;id&gt;.json,
 * master_powers/&lt;master&gt;.json and power_rules.json, so a data pack can add, replace or remove files, and /reload
 * works. One listener, so the table is published whole and atomically: prepare parses on the worker thread, apply
 * validates and publishes on the server thread. After a publish the loadouts of all players are rebuilt on their next
 * use, the stubs follow the table, and online admins hear about errors. Clients get the table through the sync event.
 */
public final class PowerTableLoader extends SimplePreparableReloadListener<PowerTableLoader.Parsed> {
	public static final Identifier ID = Veldar.id("powers");

	private static final FileToIdConverter POWER_FILES = FileToIdConverter.json("veldar/power");
	private static final FileToIdConverter MASTER_FILES = FileToIdConverter.json("veldar/master_powers");
	private static final Identifier RULES_FILE = Veldar.id("veldar/power_rules.json");

	// The running server, for the admin notice of a reload; null before the first start and after the stop
	private static volatile @Nullable MinecraftServer server;

	/** What the files said, parsed and not yet checked; problems are the parse errors. */
	public record Parsed(Map<Identifier, PowerDef> defs, Map<Identifier, List<PowerGrant>> masters, PowerRules rules, List<Problem> problems) {
	}

	private final HolderLookup.Provider registries;

	public PowerTableLoader(HolderLookup.Provider registries) {
		this.registries = registries;
	}

	// From onInitialize, after the payload types: the listener, the sync to clients and the server bookkeeping
	public static void register() {
		DataResourceLoader.get().registerReloadListener(ID, PowerTableLoader::new);
		ServerLifecycleEvents.SERVER_STARTING.register(started -> server = started);
		ServerLifecycleEvents.SERVER_STOPPED.register(stopped -> {
			server = null;
			PowerTables.clear();
		});
		// On join and after every /reload, after our apply (the event runs when the new resources are in place)
		ServerLifecycleEvents.SYNC_DATA_PACK_CONTENTS.register((player, joined) -> VeldarNetworking.sendPowerTable(player));
	}

	@Override
	protected Parsed prepare(ResourceManager manager, ProfilerFiller profiler) {
		return read(manager, registries);
	}

	@Override
	protected void apply(Parsed files, ResourceManager manager, ProfilerFiller profiler) {
		publish(files);
	}

	/**
	 * The seam of the tests: prepares and applies at once on the given manager, on the calling (server) thread, without
	 * a full resource reload (which would swap tags and loot tables under other tests). Publishes like the listener does.
	 */
	public static PowerTableValidator.Result reloadFrom(ResourceManager manager, HolderLookup.Provider registries) {
		return publish(read(manager, registries));
	}

	/** Reads and parses the files; never throws, a file that does not parse is a problem and is skipped. */
	public static Parsed read(ResourceManager manager, HolderLookup.Provider registries) {
		DynamicOps<JsonElement> ops = registries.createSerializationContext(JsonOps.INSTANCE);
		List<Problem> problems = new ArrayList<>();
		Map<Identifier, PowerDef> defs = new TreeMap<>();
		POWER_FILES.listMatchingResources(manager).forEach((file, resource) -> {
			Identifier id = POWER_FILES.fileToId(file);
			JsonElement json = json(file, resource, problems);
			if (json == null) return;
			DataResult<PowerDef> parsed = PowerDef.fileCodec(id).parse(ops, json);
			parsed.ifSuccess(def -> defs.put(id, def));
			parsed.ifError(error -> problems.add(new Problem(Level.ERROR, "файл силы " + file + ": " + error.message())));
		});
		Map<Identifier, List<PowerGrant>> masters = new TreeMap<>();
		MASTER_FILES.listMatchingResources(manager).forEach((file, resource) -> {
			Identifier master = MASTER_FILES.fileToId(file);
			JsonElement json = json(file, resource, problems);
			if (json == null) return;
			List<PowerGrant> grants = grants(file, json, ops, problems);
			if (grants != null) masters.put(master, grants);
		});
		PowerRules rules = PowerRules.DEFAULT;
		Optional<Resource> rulesFile = manager.getResource(RULES_FILE);
		if (rulesFile.isPresent()) {
			JsonElement json = json(RULES_FILE, rulesFile.get(), problems);
			if (json != null) {
				DataResult<PowerRules> parsed = PowerRules.CODEC.parse(ops, json);
				if (parsed.isSuccess()) {
					rules = parsed.getOrThrow();
				} else {
					problems.add(new Problem(Level.ERROR, "файл правил " + RULES_FILE + ": " + parsed.error().orElseThrow().message()
						+ ", взяты числа по умолчанию"));
				}
			}
		}
		return new Parsed(defs, masters, rules, problems);
	}

	// The rows of a master file one by one: a bad row is dropped, the file stays; null when the file has no grants list
	private static @Nullable List<PowerGrant> grants(Identifier file, JsonElement json, DynamicOps<JsonElement> ops, List<Problem> problems) {
		if (!(json instanceof JsonObject object) || !(object.get("grants") instanceof JsonArray rows)) {
			problems.add(new Problem(Level.ERROR, "файл мастера " + file + ": нет списка grants"));
			return null;
		}
		List<PowerGrant> grants = new ArrayList<>();
		for (int i = 0; i < rows.size(); i++) {
			DataResult<PowerGrant> parsed = PowerGrant.CODEC.parse(ops, rows.get(i));
			int row = i + 1;
			parsed.ifSuccess(grants::add);
			parsed.ifError(error -> problems.add(new Problem(Level.ERROR, "файл мастера " + file + ", строка " + row + ": " + error.message()
				+ ", строка отброшена")));
		}
		return grants;
	}

	private static @Nullable JsonElement json(Identifier file, Resource resource, List<Problem> problems) {
		try (BufferedReader reader = resource.openAsReader()) {
			return JsonParser.parseReader(reader);
		} catch (IOException | JsonParseException e) {
			problems.add(new Problem(Level.ERROR, "файл " + file + " не прочитан: " + e.getMessage()));
			return null;
		}
	}

	/**
	 * Validates and publishes. Then the stubs follow the table, every loadout is rebuilt on its next use and online
	 * admins are told how many errors there were. A failure of the validator itself (it is meant to be total) keeps the
	 * previous table and counts as one error.
	 */
	private static PowerTableValidator.Result publish(Parsed files) {
		PowerTableValidator.Result checked;
		List<Problem> problems = new ArrayList<>(files.problems());
		PowerTable table;
		try {
			Set<Identifier> known = Masters.all().stream().map(MasterDef::id).collect(Collectors.toSet());
			checked = PowerTableValidator.validate(files.defs(), files.masters(), files.rules(), known, PowerEffects::hasCodeEffect);
			problems.addAll(checked.problems());
			table = PowerTables.publish(checked.table());
		} catch (RuntimeException e) {
			Veldar.LOGGER.error("[Veldar] реестр сил: проверка упала, прежняя таблица остаётся", e);
			problems.add(new Problem(Level.ERROR, "проверка таблицы упала: " + e));
			table = PowerTables.server();
		}
		PowerTableValidator.Result result = new PowerTableValidator.Result(table, problems);
		for (Problem problem : problems) {
			if (problem.level() == Level.ERROR) {
				Veldar.LOGGER.error("[Veldar] реестр сил: {}", problem.message());
			} else {
				Veldar.LOGGER.warn("[Veldar] реестр сил: {}", problem.message());
			}
		}
		Veldar.LOGGER.info("[Veldar] реестр сил: сил {}, мастеров {}, ревизия {}", table.defs().size(), table.masters().size(), table.revision());
		PowerEffects.reconcile(table);
		// Loadouts hold PowerDef and PowerGrant objects of the old table
		LoadoutService.invalidateAll();
		MinecraftServer running = server;
		if (running != null && result.errors() > 0) {
			AdminChannel.send(running, Component.translatable(Texts.ADMIN_POWER_TABLE_ERRORS, result.errors()));
		}
		return result;
	}
}
