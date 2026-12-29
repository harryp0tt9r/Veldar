package dev.veldar.recall;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import io.netty.buffer.ByteBuf;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

import dev.veldar.Veldar;
import dev.veldar.artifact.Artifacts;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.master.Masters;
import dev.veldar.net.RecallMenuActionPayload;
import dev.veldar.net.RecallMenuRequestPayload;
import dev.veldar.net.RecallMenuViewPayload;

public final class RecallSelection {
	public record Key(Identifier master, UUID instance) {
		static final Codec<Key> CODEC = RecordCodecBuilder.create(i -> i.group(
			Identifier.CODEC.fieldOf("master").forGetter(Key::master),
			UUIDUtil.CODEC.fieldOf("instance").forGetter(Key::instance)
		).apply(i, Key::new));

		public static final StreamCodec<ByteBuf, Key> STREAM_CODEC = StreamCodec.composite(
			Identifier.STREAM_CODEC, Key::master,
			UUIDUtil.STREAM_CODEC, Key::instance,
			Key::new);
	}

	static final AttachmentType<Key> PRIMARY = AttachmentRegistry.create(Veldar.id("recall_primary"),
		builder -> builder.persistent(Key.CODEC).copyOnDeath());

	// Compatibility with names already present on loaded physical stacks. Even empty results are cached.
	private static final int NAME_CACHE_TICKS = 100;
	private record VisibleNames(int updatedTick, Map<Key, String> names) {
	}
	private static final AttachmentType<VisibleNames> VISIBLE_NAMES = AttachmentRegistry.create(
		Veldar.id("recall_visible_names"), builder -> { });

	private RecallSelection() {
	}

	static void init() {
		// Class initialization registers the attachment before players are loaded.
	}

	static boolean eligible(ServerPlayer player, MasterRegistry registry, Identifier master, @Nullable MasterEntry entry) {
		return entry != null && entry.isOwner(player.getUUID()) && entry.stage() >= 2 && Masters.byId(master).isPresent()
			&& !registry.isLost(master, entry.instance());
	}

	static List<Key> candidates(ServerPlayer player) {
		MasterRegistry registry = MasterRegistry.get(player.level().getServer());
		return registry.instances().stream()
			.filter(instance -> eligible(player, registry, instance.master(), instance.entry()))
			.map(instance -> new Key(instance.master(), instance.entry().instance())).toList();
	}

	static @Nullable Key primary(ServerPlayer player, List<Key> eligible) {
		Key chosen = player.getAttached(PRIMARY);
		if (chosen != null && eligible.contains(chosen)) return chosen;
		return eligible.isEmpty() ? null : eligible.getFirst();
	}

	private static boolean canEdit(ServerPlayer player, Key key) {
		if (!player.isAlive() || player.isSpectator()) return false;
		var registry = MasterRegistry.get(player.level().getServer());
		if (!eligible(player, registry, key.master(), registry.entry(key.master(), key.instance()))
				|| !Recall.idle(player) || Recall.pending(key.master(), key.instance())) {
			return Recall.refuse(player, "unavailable");
		}
		return true;
	}

	static boolean assign(ServerPlayer player, Key key) {
		if (!canEdit(player, key)) return false;
		player.setAttached(PRIMARY, key);
		return true;
	}

	static boolean rename(ServerPlayer player, Key key, String name) {
		if (!canEdit(player, key)) return false;
		if (name.length() > RecallMenuViewPayload.NAME_LIMIT || name.codePoints().anyMatch(c -> c == '§'
				|| Character.isISOControl(c) || Character.getType(c) == Character.FORMAT
				|| c == 0x2028 || c == 0x2029)) return Recall.refuse(player, "unavailable");
		RecallNames.get(player.level().getServer()).set(key, name.strip());
		return true;
	}

	public static void request(ServerPlayer player, RecallMenuRequestPayload request) {
		if (!player.isAlive() || player.isSpectator() || !ServerPlayNetworking.canSend(player, RecallMenuViewPayload.TYPE)
				|| !VeldarAttachments.runtime(player).admitAbilityRequest(player.level().getServer().getTickCount())) return;
		ServerPlayNetworking.send(player, view(player, request.requestId(), request.page()));
	}

	public static void act(ServerPlayer player, RecallMenuActionPayload action) {
		if (!Recall.admitPress(player) || !ServerPlayNetworking.canSend(player, RecallMenuViewPayload.TYPE)) return;
		if (action.name().isPresent()) rename(player, action.key(), action.name().orElseThrow());
		else if (action.setPrimary()) assign(player, action.key());
		else Recall.pressExact(player, action.key());
		ServerPlayNetworking.send(player, view(player, action.requestId(), action.page()));
	}

	static RecallMenuViewPayload view(ServerPlayer player, UUID requestId, int requestedPage) {
		List<Key> eligible = candidates(player);
		Key primary = primary(player, eligible);
		int lastPage = eligible.isEmpty() ? 0 : (eligible.size() - 1) / RecallMenuViewPayload.PAGE_SIZE;
		int page = Math.clamp(requestedPage, 0, lastPage);
		int from = page * RecallMenuViewPayload.PAGE_SIZE;
		List<Key> slice = eligible.subList(from, Math.min(eligible.size(), from + RecallMenuViewPayload.PAGE_SIZE));
		var savedNames = RecallNames.get(player.level().getServer());
		Map<Key, String> customNames = slice.stream().anyMatch(key -> savedNames.name(key) == null)
			? visibleNames(player, eligible, savedNames) : Map.of();
		List<RecallMenuViewPayload.Entry> entries = new ArrayList<>();
		for (Key key : slice) {
			String name = savedNames.name(key);
			if (name == null) name = customNames.get(key);
			entries.add(new RecallMenuViewPayload.Entry(key, Optional.ofNullable(name).filter(value -> !value.isBlank()), key.equals(primary)));
		}
		return new RecallMenuViewPayload(requestId, page, lastPage, entries);
	}

	private static Map<Key, String> visibleNames(ServerPlayer player, List<Key> eligible, RecallNames savedNames) {
		int tick = player.level().getServer().getTickCount();
		VisibleNames cached = player.getAttached(VISIBLE_NAMES);
		if (cached != null && tick - cached.updatedTick() < NAME_CACHE_TICKS) return cached.names();
		Set<Key> unnamed = Set.copyOf(eligible.stream().filter(key -> savedNames.name(key) == null).toList());
		Map<Key, String> names = findNames(player, unnamed);
		player.setAttached(VISIBLE_NAMES, new VisibleNames(tick, names));
		return names;
	}

	private static Map<Key, String> findNames(ServerPlayer player, Set<Key> keys) {
		if (keys.isEmpty()) return Map.of();
		var server = player.level().getServer();
		var registry = MasterRegistry.get(server);
		Map<Key, String> names = new HashMap<>();
		Map<Key, Integer> copies = new HashMap<>();
		for (var level : server.getAllLevels()) {
			for (var original : RecallSource.findOriginals(level, keys, registry)) {
				var stack = original.stack();
				var data = Artifacts.data(stack);
				Key key = new Key(data.master().orElseThrow(), data.instance());
				Component custom = stack.get(DataComponents.CUSTOM_NAME);
				if (copies.merge(key, 1, Integer::sum) == 1 && custom != null) {
					names.put(key, custom.getString(RecallMenuViewPayload.NAME_LIMIT));
				} else {
					names.remove(key);
				}
			}
		}
		return names;
	}
}
