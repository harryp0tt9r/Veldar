package dev.veldar.mana;

import java.util.function.BiConsumer;

import org.jspecify.annotations.Nullable;

import net.minecraft.server.level.ServerPlayer;

import dev.veldar.accessory.Accessories;
import dev.veldar.net.ManaPayload;
import dev.veldar.net.VeldarNetworking;

/**
 * What the player's own client is told about its Ether, and when (docs/MANA_CORE.md, «Сервер и синхронизация»). A
 * payload goes out on login, respawn and a change of world, on every spend and command, on a change of the reserve, the
 * rate or the bed's warmth, and once per 100 ticks while the flask is not full, and once more when it fills. Drops are
 * coalesced: at most one payload per second, flagged «spent». With a full flask and nothing happening there is none.
 */
public final class ManaSync {
	// Ticks between the payloads of the drops, and of the regeneration's reminder while the flask is not full
	public static final int DROP_WINDOW = 20;
	public static final int REFRESH_PERIOD = 100;

	// Where payloads go: the network by default; a test puts a recorder in
	private static volatile BiConsumer<ServerPlayer, ManaPayload> sender = VeldarNetworking::sendMana;

	private ManaSync() {
	}

	// Installs a sender (null: the network again) and returns the one that was there
	public static BiConsumer<ServerPlayer, ManaPayload> setSender(@Nullable BiConsumer<ServerPlayer, ManaPayload> replacement) {
		BiConsumer<ServerPlayer, ManaPayload> before = sender;
		sender = replacement != null ? replacement : VeldarNetworking::sendMana;
		return before;
	}

	// What the client would be told now
	public static ManaPayload payload(ServerPlayer player, boolean spent) {
		ManaRuntime runtime = ManaService.runtime(player);
		return payload(player, runtime, spent, ManaService.now(player));
	}

	private static ManaPayload payload(ServerPlayer player, ManaRuntime runtime, boolean spent, long now) {
		return payload(player, runtime, spent, false, now);
	}

	private static ManaPayload payload(ServerPlayer player, ManaRuntime runtime, boolean spent, boolean drip, long now) {
		int zone = ManaRules.coldZone(ManaService.centi(player), ManaService.maxCenti(player));
		return new ManaPayload(ManaService.centi(player), ManaService.maxCenti(player), ManaRules.rateCenti(player), (byte) zone,
			(byte) (flags(player, runtime, now) | (spent ? ManaPayload.FLAG_SPENT : 0) | (drip ? ManaPayload.FLAG_DRIP : 0)));
	}

	// The flags that describe the current state
	private static int flags(ServerPlayer player, ManaRuntime runtime, long now) {
		int flags = runtime.warm(now) ? ManaPayload.FLAG_BED_WARM : 0;
		if (ManaRules.secondWindOpen(player)) flags |= ManaPayload.FLAG_SECOND_WIND;
		if (ManaRules.placeFactor(player) == ManaRules.HEARTH_FACTOR) flags |= ManaPayload.FLAG_HEARTH;
		if (Accessories.hasBelt(player)) flags |= ManaPayload.FLAG_BELT;
		return flags;
	}

	/**
	 * Sends the current state now. spent marks a payload that follows a spend, a drop or a drain; the flask flashes its
	 * surface for the drops' one (drip). Whatever was waiting for the drops' window is told in this one.
	 */
	public static void send(ServerPlayer player, boolean spent) {
		send(player, spent, false);
	}

	static void send(ServerPlayer player, boolean spent, boolean drip) {
		ManaRuntime runtime = ManaService.runtime(player);
		long now = ManaService.now(player);
		ManaPayload payload = payload(player, runtime, spent, drip, now);
		runtime.sentCenti = payload.centi();
		runtime.sentMax = payload.maxCenti();
		runtime.sentRate = payload.rateCentiPerSec();
		runtime.sentZone = payload.zone();
		runtime.sentFlags = payload.stateFlags();
		runtime.sentTick = now;
		runtime.pendingDrop = false;
		sender.accept(player, payload);
	}

	/**
	 * A drop (or a drain) took Ether: told at once when the last payload is older than the window or the cold zone changed,
	 * else in the first pass after it. At most one payload per second whatever the number of drops within one zone.
	 */
	static void drop(ServerPlayer player) {
		ManaRuntime runtime = ManaService.runtime(player);
		int zone = ManaRules.coldZone(ManaService.centi(player), ManaService.maxCenti(player));
		if (zone != runtime.sentZone || runtime.sinceSent(ManaService.now(player)) >= DROP_WINDOW) {
			send(player, true, true);
		} else {
			runtime.pendingDrop = true;
		}
	}

	/**
	 * The once-per-second look: a changed reserve, rate, zone or warmth is told at once; the drops that waited are told when
	 * the window allows; while the flask is not full a reminder every 100 ticks; and the value it filled up to.
	 */
	static void afterPass(ServerPlayer player, ManaRuntime runtime, long now) {
		int max = ManaService.maxCenti(player);
		int centi = ManaService.centi(player);
		int zone = ManaRules.coldZone(centi, max);
		boolean changed = max != runtime.sentMax || ManaRules.rateCenti(player) != runtime.sentRate || zone != runtime.sentZone
			|| flags(player, runtime, now) != runtime.sentFlags;
		long since = runtime.sinceSent(now);
		if (changed) {
			send(player, runtime.pendingDrop, runtime.pendingDrop);
		} else if (runtime.pendingDrop && since >= DROP_WINDOW) {
			send(player, true, true);
		} else if (centi < max && since >= REFRESH_PERIOD) {
			send(player, false);
		} else if (centi >= max && centi != runtime.sentCenti && !runtime.pendingDrop) {
			send(player, false);
		}
	}

	// A change of the reserve or the rate between passes (an equipment change): told when it differs from the last payload
	static void ifChanged(ServerPlayer player) {
		ManaRuntime runtime = ManaService.runtime(player);
		int zone = ManaRules.coldZone(ManaService.centi(player), ManaService.maxCenti(player));
		if (ManaService.maxCenti(player) != runtime.sentMax || ManaRules.rateCenti(player) != runtime.sentRate || zone != runtime.sentZone
				|| flags(player, runtime, ManaService.now(player)) != runtime.sentFlags) {
			send(player, false);
		}
	}
}
