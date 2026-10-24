package dev.veldar.rite;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

import org.jspecify.annotations.Nullable;

import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.JsonOps;

import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.resource.v1.DataResourceLoader;

import dev.veldar.Veldar;

/**
 * The Ether rites of the data (docs/dev/MANA_CORE.md, «Common settings in JSON», `ether_rite`): read from
 * data/&lt;ns&gt;/veldar/ether_rite/&lt;id&gt;.json by a reload listener of their own, so a data pack can add, replace or remove
 * a rite and /reload works. One volatile map, replaced whole; a file that does not parse is logged and skipped (the rite is
 * then off, which is also what a data pack that removes the file wants). Cleared on SERVER_STOPPED.
 */
public final class EtherRites {
	public static final Identifier ID = Veldar.id("ether_rites");
	private static final FileToIdConverter FILES = FileToIdConverter.json("veldar/ether_rite");

	// By order, 1 to 4
	private static volatile Map<Integer, EtherRite> rites = Map.of();

	private EtherRites() {
	}

	public static void register() {
		DataResourceLoader.get().registerReloadListener(ID, (ResourceManagerReloadListener) manager -> publish(read(manager)));
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> rites = Map.of());
	}

	/** Reads and parses the files; never throws. Two files with the same order: the later id wins and the clash is logged. */
	public static Map<Integer, EtherRite> read(ResourceManager manager) {
		Map<Integer, EtherRite> out = new TreeMap<>();
		FILES.listMatchingResources(manager).forEach((file, resource) -> {
			Identifier id = FILES.fileToId(file);
			JsonElement json = json(file, resource);
			if (json == null) return;
			DataResult<EtherRite> parsed = EtherRite.fileCodec(id).parse(JsonOps.INSTANCE, json);
			parsed.ifError(error -> Veldar.LOGGER.error("[Veldar] обряд Эфира {}: {}", file, error.message()));
			parsed.ifSuccess(rite -> {
				EtherRite before = out.put(rite.order(), rite);
				if (before != null) Veldar.LOGGER.warn("[Veldar] обряды Эфира {} и {} оба с номером {}", before.id(), rite.id(), rite.order());
			});
		});
		return out;
	}

	private static @Nullable JsonElement json(Identifier file, Resource resource) {
		try (BufferedReader reader = resource.openAsReader()) {
			return JsonParser.parseReader(reader);
		} catch (IOException | JsonParseException e) {
			Veldar.LOGGER.error("[Veldar] обряд Эфира {} не прочитан: {}", file, e.getMessage());
			return null;
		}
	}

	public static void publish(Map<Integer, EtherRite> loaded) {
		rites = Map.copyOf(loaded);
		Veldar.LOGGER.info("[Veldar] обрядов Эфира: {}", rites.size());
	}

	// The rite with this order (1 to 4), if the data has it
	public static Optional<EtherRite> byOrder(int order) {
		return Optional.ofNullable(rites.get(order));
	}

	public static Map<Integer, EtherRite> all() {
		return rites;
	}

	// The reserve the rite gives, 0 for a rite the data does not have
	public static int gain(int order) {
		EtherRite rite = rites.get(order);
		return rite == null ? 0 : rite.gain();
	}
}
