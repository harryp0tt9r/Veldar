package dev.veldar.sign;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.ToLongFunction;

import org.jspecify.annotations.Nullable;

import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

import dev.veldar.net.SignsPayload;
import dev.veldar.net.VeldarNetworking;
import dev.veldar.scheduler.VeldarScheduler;

/**
 * The signs row's server side (docs/MASTER_POWERS.md, «Свои знаки»; docs/dev/MANA_CORE.md, «Sign row»): what hangs on a
 * player (Набат's edge, «Выручаю», «Долг Ложа», «Падучих: N», later every power's own) as a list of Sign in the order the
 * signs came, told to his own client in one payload whenever it changes, at login, after a respawn and after a change of
 * world. The client draws and counts the rings down; the server decides what is on. Generic: a sign is an id, the whole time
 * of its ring (0: none), the time left and an optional number; the sprite and the name come from the id (Sign).
 * <p>
 * The owners of the signs add and take them off (Tocsin, LodgeDebt, CatchFall); a sign with a ring that runs out is taken
 * off here as a net under them (every second). Kept in server memory by player UUID: dropped when the player leaves, and a
 * death sheds every sign (the edge and the debt do not survive it; a sign that does is set again by its owner). A set that
 * changes nothing (same total, same number, an end within two ticks) sends nothing. Server thread only.
 */
public final class SignService {
	public static final int SWEEP_PERIOD = 20;
	// A sign set again with an end this close to the stored one is the same sign: no payload
	private static final int END_TOLERANCE = 2;

	private static final class Entry {
		int total;
		long end;
		int number;
	}

	private static final Map<UUID, LinkedHashMap<Identifier, Entry>> SIGNS = new HashMap<>();
	private static volatile ToLongFunction<MinecraftServer> clock = MinecraftServer::getTickCount;
	// Where payloads go: the network by default; a test puts a recorder in
	private static volatile BiConsumer<ServerPlayer, SignsPayload> sender = VeldarNetworking::sendSigns;

	private SignService() {
	}

	public static void init() {
		ServerPlayerEvents.JOIN.register(SignService::send);
		ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, player, alive) -> {
			if (!alive) SIGNS.remove(player.getUUID());
			send(player);
		});
		ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, origin, destination) -> send(player));
		ServerPlayerEvents.LEAVE.register(player -> SIGNS.remove(player.getUUID()));
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> SIGNS.clear());
		ServerLifecycleEvents.SERVER_STARTING.register(server -> SIGNS.clear());
		VeldarScheduler.every(SWEEP_PERIOD, "signs", SignService::sweep);
	}

	// Replaces the clock (the server tick counter by default), for tests; returns the one that was there
	public static ToLongFunction<MinecraftServer> setClock(@Nullable ToLongFunction<MinecraftServer> replacement) {
		ToLongFunction<MinecraftServer> before = clock;
		clock = replacement != null ? replacement : MinecraftServer::getTickCount;
		return before;
	}

	// Installs a sender (null: the network again) and returns the one that was there
	public static BiConsumer<ServerPlayer, SignsPayload> setSender(@Nullable BiConsumer<ServerPlayer, SignsPayload> replacement) {
		BiConsumer<ServerPlayer, SignsPayload> before = sender;
		sender = replacement != null ? replacement : VeldarNetworking::sendSigns;
		return before;
	}

	private static long now(ServerPlayer player) {
		return clock.applyAsLong(player.level().getServer());
	}

	// ----- Adding and taking off

	/**
	 * Hangs the sign on the player, or sets it again when it is there (it keeps its place in the row): total ticks of ring (0: no
	 * ring), remaining of them left now, number written on it (Sign.NO_NUMBER: none). Tells the client when anything shows
	 * differently. Returns whether a payload went out.
	 */
	public static boolean set(ServerPlayer player, Identifier id, int total, int remaining, int number) {
		long now = now(player);
		int left = total <= 0 ? 0 : Math.max(0, Math.min(remaining, total));
		long end = now + left;
		LinkedHashMap<Identifier, Entry> mine = SIGNS.computeIfAbsent(player.getUUID(), key -> new LinkedHashMap<>());
		Entry entry = mine.get(id);
		if (entry != null && entry.total == Math.max(0, total) && entry.number == number && Math.abs(entry.end - end) <= END_TOLERANCE) return false;
		if (entry == null) {
			entry = new Entry();
			mine.put(id, entry);
		}
		entry.total = Math.max(0, total);
		entry.end = end;
		entry.number = number;
		send(player);
		return true;
	}

	// A sign without a ring
	public static boolean set(ServerPlayer player, Identifier id, int number) {
		return set(player, id, 0, 0, number);
	}

	// Changes only the number of a sign that is on (its ring runs on); false when it is not on or the number is the same
	public static boolean number(ServerPlayer player, Identifier id, int number) {
		Entry entry = entry(player, id);
		if (entry == null || entry.number == number) return false;
		entry.number = number;
		send(player);
		return true;
	}

	// Takes the sign off; false when it was not on
	public static boolean remove(ServerPlayer player, Identifier id) {
		LinkedHashMap<Identifier, Entry> mine = SIGNS.get(player.getUUID());
		if (mine == null || mine.remove(id) == null) return false;
		if (mine.isEmpty()) SIGNS.remove(player.getUUID());
		send(player);
		return true;
	}

	// Takes every sign off the player at once (an operator's reset, a test)
	public static void clear(ServerPlayer player) {
		if (SIGNS.remove(player.getUUID()) != null) send(player);
	}

	// Every player's signs forgotten, nothing sent (a test's cleanup, the end of a run)
	public static void clearAll() {
		SIGNS.clear();
	}

	// A player whose connection is gone: nothing of him kept
	public static void forget(UUID player) {
		SIGNS.remove(player);
	}

	private static @Nullable Entry entry(ServerPlayer player, Identifier id) {
		LinkedHashMap<Identifier, Entry> mine = SIGNS.get(player.getUUID());
		return mine == null ? null : mine.get(id);
	}

	// ----- Reading

	public static boolean has(ServerPlayer player, Identifier id) {
		return entry(player, id) != null;
	}

	/** The signs now, in the order they came; a ring that has run out shows no time left. */
	public static List<Sign> signs(ServerPlayer player) {
		LinkedHashMap<Identifier, Entry> mine = SIGNS.get(player.getUUID());
		if (mine == null) return List.of();
		long now = now(player);
		List<Sign> out = new ArrayList<>(mine.size());
		mine.forEach((id, entry) -> out.add(new Sign(id, entry.total, entry.total <= 0 ? 0 : (int) Math.max(0L, Math.min(entry.total, entry.end - now)), entry.number)));
		return out;
	}

	// ----- Telling the client

	// The whole row to the player's own client (also when it is empty, which tells a client that a sign went)
	public static void send(ServerPlayer player) {
		sender.accept(player, new SignsPayload(signs(player)));
	}

	// The net under the owners: a sign whose ring ran out is taken off; the client is told once for all of them
	public static void sweep(MinecraftServer server) {
		if (SIGNS.isEmpty()) return;
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			LinkedHashMap<Identifier, Entry> mine = SIGNS.get(player.getUUID());
			if (mine == null) continue;
			long now = now(player);
			boolean changed = false;
			for (Iterator<Entry> it = mine.values().iterator(); it.hasNext();) {
				Entry entry = it.next();
				if (entry.total > 0 && entry.end <= now) {
					it.remove();
					changed = true;
				}
			}
			if (mine.isEmpty()) SIGNS.remove(player.getUUID());
			if (changed) send(player);
		}
	}
}
