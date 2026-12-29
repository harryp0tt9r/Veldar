package dev.veldar.upgrade;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

import org.jspecify.annotations.Nullable;

import com.google.gson.JsonElement;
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
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerGrant;
import dev.veldar.power.table.PowerTables;
import dev.veldar.text.AdminChannel;

/** Independent atomic loader for data/<namespace>/upgrade/**.json. */
public final class UpgradeLoader extends SimplePreparableReloadListener<UpgradeLoader.Parsed> {
	public static final Identifier ID = Veldar.id("upgrades");
	private static final FileToIdConverter FILES = FileToIdConverter.json("upgrade");
	private static volatile @Nullable MinecraftServer server;

	private final HolderLookup.Provider registries;

	private UpgradeLoader(HolderLookup.Provider registries) {
		this.registries = registries;
	}

	public static void register() {
		DataResourceLoader.get().registerReloadListener(ID, UpgradeLoader::new);
		ServerLifecycleEvents.SERVER_STARTING.register(started -> {
			server = started;
			Upgrades.starting(started);
		});
		ServerLifecycleEvents.SERVER_STOPPED.register(stopped -> {
			server = null;
			Upgrades.stopped();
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

	/** Test seam: the same parse, validation and whole-table publication as the real listener. */
	public static UpgradeReloadResult reloadFrom(ResourceManager manager, HolderLookup.Provider registries) {
		return publish(read(manager, registries));
	}

	public static Parsed read(ResourceManager manager, HolderLookup.Provider registries) {
		DynamicOps<JsonElement> ops = registries.createSerializationContext(JsonOps.INSTANCE);
		Map<Identifier, UpgradeStep> steps = new TreeMap<>(java.util.Comparator.comparing(Identifier::toString));
		List<String> errors = new ArrayList<>();
		FILES.listMatchingResources(manager).forEach((file, resource) -> {
			Identifier id = FILES.fileToId(file);
			try (BufferedReader reader = resource.openAsReader()) {
				JsonElement json = JsonParser.parseReader(reader);
				DataResult<UpgradeStep> decoded = UpgradeStep.CODEC.parse(ops, json);
				Optional<UpgradeStep> step = decoded.result();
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

	private static UpgradeReloadResult publish(Parsed parsed) {
		List<String> errors = new ArrayList<>(parsed.errors());
		Map<Identifier, List<UpgradeStep>> stages = new LinkedHashMap<>();
		Map<Identifier, List<UpgradeStep>> tuning = new LinkedHashMap<>();
		Map<String, Identifier> seen = new HashMap<>();
		parsed.steps().forEach((file, step) -> validate(file, step, stages, tuning, seen, errors));
		UpgradeTable table = Upgrades.publish(new UpgradeTable(stages, tuning, 0));
		for (String error : errors) Veldar.LOGGER.error("[Veldar] реестр улучшений: {}", error);
		Veldar.LOGGER.info("[Veldar] реестр улучшений: stage {}, tuning {}, ошибок {}, ревизия {}", stages.size(), tuning.size(),
			errors.size(), table.revision());
		LoadoutService.invalidateAll();
		MinecraftServer running = server;
		if (running != null && !errors.isEmpty()) {
			AdminChannel.send(running, Component.literal("Ошибки данных улучшений: " + errors.size() + "; подробности в журнале"));
		}
		return new UpgradeReloadResult(table, errors);
	}

	private static void validate(Identifier file, UpgradeStep step, Map<Identifier, List<UpgradeStep>> stages,
			Map<Identifier, List<UpgradeStep>> tuning, Map<String, Identifier> seen, List<String> errors) {
		if (!step.validShape()) {
			errors.add(file + ": укажите ровно одно из stage и tuning");
			return;
		}
		if (!step.incompatibleWith().isEmpty() && (step.tuning().isEmpty()
				|| step.incompatibleWith().contains(step.tuning().orElseThrow()))) {
			errors.add(file + ": incompatible_with допустим только для доводки и не может ссылаться на неё саму");
			return;
		}
		Optional<MasterDef> def = Masters.byId(step.master());
		if (def.isEmpty()) {
			errors.add(file + ": неизвестный мастер " + step.master());
			return;
		}
		if (step.requiredStage() > def.get().maxStage() || step.stage().orElse(0) > def.get().maxStage()) {
			errors.add(file + ": ступень вне границ мастера " + step.master());
			return;
		}
		for (PowerGrant grant : step.adds()) {
			if (PowerTables.server().defs().get(grant.power()) == null) {
				errors.add(file + ": неизвестная сила " + grant.power());
				return;
			}
		}
		String key = step.master() + (step.stage().isPresent() ? "/stage/" + step.stage().orElseThrow()
			: "/tuning/" + step.tuning().orElseThrow());
		Identifier previous = seen.putIfAbsent(key, file);
		if (previous != null) {
			errors.add(file + ": шаг уже определён в " + previous);
			return;
		}
		(step.stage().isPresent() ? stages : tuning).computeIfAbsent(step.master(), ignored -> new ArrayList<>()).add(step);
	}

	public record Parsed(Map<Identifier, UpgradeStep> steps, List<String> errors) {
		public Parsed {
			steps = Map.copyOf(steps);
			errors = List.copyOf(errors);
		}
	}
}
