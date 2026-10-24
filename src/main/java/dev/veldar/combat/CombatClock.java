package dev.veldar.combat;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.ToLongFunction;

import org.jspecify.annotations.Nullable;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

import dev.veldar.Veldar;
import dev.veldar.power.PowerDef;
import dev.veldar.power.table.PowerTables;

/**
 * The combat clock (docs/MASTER_POWERS.md «PvP», docs/MANA_CORE.md «Места, сон, смерть»): ten seconds (power_rules.json
 * combat_ticks, 200) after a hit of this player on another player. It is the attacker's clock only: the victim, a pet's
 * hit, a mob and self-damage never start it (CombatEvents). While it runs the places are silent (the Hearth does not
 * triple the Ether, ManaRules.placeFactor) and a power with silent_in_combat does not answer (PowerDispatcher).
 * <p>
 * The truth is a map in server memory, player UUID -> the tick of the last hit, never written to disk: it survives a
 * relog and a death within one server run (a few seconds off the server must not end the ten), is pruned when a hit
 * comes and when a player leaves, and is cleared when the server stops. The clock is the server tick counter, like the
 * Ether's accrual and the scheduler: it keeps counting under /tick freeze, which stops the overworld's game time (the
 * cooldowns' clock) while the players and their item cooldowns carry on, so ten seconds of combat stay ten seconds of
 * play. The counter starts over when an integrated server is reopened in the same JVM, so a hit in the future counts as
 * long past. The length is read from the published rules at every look, so a reload that changes combat_ticks changes the
 * running clocks too. Server thread only.
 * <p>
 * A silent whole power is flagged silent_in_combat in its JSON. An ACTIVE one (Скок, К огню, Перекладные) is refused by
 * the dispatcher itself; the dispatcher never walks a PASSIVE one (Набат, Поводырь), so its code asks silences where it
 * acts, and so does the completion of К огню (hearth_path, ChannelService). The silent PARTS of powers that are still stubs
 * will read inCombat where they act: the heal of Жажда (thirst), the speed on Вешки (waymarks), the chain of Звёздная
 * дорога (star_road), «Милость» and «Вернуть» of Был человек (once_human).
 */
public final class CombatClock {
	private static final Map<UUID, Long> LAST_HIT = new HashMap<>();
	private static volatile ToLongFunction<MinecraftServer> clock = MinecraftServer::getTickCount;

	private CombatClock() {
	}

	public static void init() {
		ServerPlayerEvents.LEAVE.register(player -> prune(player.level().getServer()));
		// Fired at the end of stopServer: an integrated server reopened in the same JVM starts with nobody in combat.
		// STARTING is the fallback for a stopServer that threw before its end
		ServerLifecycleEvents.SERVER_STOPPED.register(CombatClock::onServerStopped);
		ServerLifecycleEvents.SERVER_STARTING.register(server -> LAST_HIT.clear());
	}

	// True while the player's combat clock runs
	public static boolean inCombat(ServerPlayer player) {
		return remaining(player) > 0;
	}

	// True when the power is silent in combat and the player's clock runs: the one place that reads the flag with the clock
	public static boolean silences(ServerPlayer player, PowerDef power) {
		return power.silentInCombat() && inCombat(player);
	}

	// Ticks the clock still has to run; 0 when the player is not in combat
	public static int remaining(ServerPlayer player) {
		Long last = LAST_HIT.get(player.getUUID());
		if (last == null) return 0;
		return left(last, now(player.level().getServer()), length());
	}

	/**
	 * The player hit another player: the clock starts, or starts over for the full length. Expired clocks of everyone are
	 * dropped on the way. Returns the ticks it will run.
	 */
	public static int start(ServerPlayer player) {
		MinecraftServer server = player.level().getServer();
		prune(server);
		LAST_HIT.put(player.getUUID(), now(server));
		return length();
	}

	// The player's clock ends now (a test; no rule ends a clock early)
	public static void clear(ServerPlayer player) {
		LAST_HIT.remove(player.getUUID());
	}

	// Tests only: a hit at an explicit tick, the future ones included
	public static void startAt(ServerPlayer player, long tick) {
		LAST_HIT.put(player.getUUID(), tick);
	}

	// Replaces the clock (the server tick count by default), for tests; returns the one that was there
	public static ToLongFunction<MinecraftServer> setClock(@Nullable ToLongFunction<MinecraftServer> replacement) {
		ToLongFunction<MinecraftServer> before = clock;
		clock = replacement != null ? replacement : MinecraftServer::getTickCount;
		return before;
	}

	// Tests only: the whole store, to put back after a step that clears it
	public static Map<UUID, Long> snapshot() {
		return Map.copyOf(LAST_HIT);
	}

	public static void restore(Map<UUID, Long> saved) {
		LAST_HIT.clear();
		LAST_HIT.putAll(saved);
	}

	// Registered on SERVER_STOPPED: nothing of this run survives into the next
	public static void onServerStopped(MinecraftServer server) {
		if (!LAST_HIT.isEmpty()) Veldar.LOGGER.info("[Veldar] боевые часы забыты: сервер остановлен ({} игроков)", LAST_HIT.size());
		LAST_HIT.clear();
	}

	// What power_rules.json says now (the shipped table, or the rules' defaults before one is published)
	private static int length() {
		return PowerTables.server().rules().combatTicks();
	}

	private static long now(MinecraftServer server) {
		return clock.applyAsLong(server);
	}

	// A hit at last, looked at on now with a clock of length ticks: what is left; a hit in the future counts as long past
	private static int left(long last, long now, int length) {
		long gone = now - last;
		return gone < 0 || gone >= length ? 0 : (int) (length - gone);
	}

	private static void prune(MinecraftServer server) {
		long now = now(server);
		int length = length();
		LAST_HIT.values().removeIf(last -> left(last, now, length) == 0);
	}
}
