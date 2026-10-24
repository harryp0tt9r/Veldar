package dev.veldar.patrol;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;

import net.fabricmc.fabric.api.entity.event.v1.EntitySleepEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.util.EventResult;

import dev.veldar.power.LoadoutEntry;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerSlot;
import dev.veldar.scheduler.VeldarScheduler;
import dev.veldar.text.Texts;

/**
 * Право караула, the free part of stage 1 of the Ночница helmet (docs/powers/night_hag.md): while a guard stands watch, a friend
 * may lie down to sleep with monsters near. Only in the Overworld (in the Nether and the End a bed explodes).
 * <ul>
 * <li><b>The guard</b> is a player other than the sleeper who is in the sleeper's world, within guard_radius (24) of him, alive,
 * awake (not sleeping) and not a spectator, and wears the genuine helmet whose loadout sounds the Обход (worn, granted, stage 1
 * or more). The guard cannot be his own guard. No bed, no light and no key: the helmet gives no light and stops no spawning.</li>
 * <li><b>The event.</b> EntitySleepEvents.ALLOW_NEARBY_MONSTERS is asked by ServerPlayer.startSleepInBed for every player who is
 * not in creative (javap 26.3), with vanilla's own verdict: true when no monster is within 8 blocks horizontally and 5
 * vertically of the bed. Where vanilla refuses and a guard is near, the sleep is allowed. Without a guard vanilla's refusal stands.</li>
 * <li><b>The line.</b> The sleeper reads «Ночница в карауле: спите» on the action bar. The event runs before the rest of
 * startSleepInBed, which ends by announcing the sleep status («1/2 players sleeping») on the action bar of every player of the
 * world and so would cover a line sent from the event: the sleeper is remembered there and told at the end of the same tick, when
 * he lies in the bed and a guard still keeps watch (javap 26.3).</li>
 * <li><b>Woken by a blow.</b> Nothing to add: LivingEntity.hurtServer stops the sleep of anything it hurts (javap 26.3), so a
 * zombie that reaches a sleeper wakes him. The mixin on SleepStatus that would let a night be skipped while monsters are near
 * is deferred until the playtests (docs/dev/powers/night_hag.md): the server's playersSleepingPercentage decides it.</li>
 * </ul>
 * Server thread only.
 */
public final class NightWatch {
	private NightWatch() {
	}

	// The scheduler task that tells the sleepers the guard allowed, at the end of every tick
	public static final String TASK = "night_watch";

	// Sleepers the guard allowed during this tick, who are told when it ends (server thread only)
	private static final Set<UUID> ALLOWED = new LinkedHashSet<>();

	public static void init() {
		EntitySleepEvents.ALLOW_NEARBY_MONSTERS.register(NightWatch::allowNearbyMonsters);
		VeldarScheduler.every(1, TASK, NightWatch::pass);
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> forgetAll());
		ServerLifecycleEvents.SERVER_STARTING.register(server -> forgetAll());
	}

	// vanillaResult is true when vanilla found no monster near the bed: then there is nothing to allow
	static EventResult allowNearbyMonsters(Player player, BlockPos pos, boolean vanillaResult) {
		if (vanillaResult || !(player instanceof ServerPlayer sleeper) || guard(sleeper) == null) return EventResult.PASS;
		ALLOWED.add(sleeper.getUUID());
		return EventResult.ALLOW;
	}

	/**
	 * End of every tick: a sleeper the guard allowed in this tick is told, after vanilla's own status line, if he lies in the bed
	 * (the sleep may have failed for another reason) and a guard still keeps watch.
	 */
	public static void pass(MinecraftServer server) {
		if (ALLOWED.isEmpty()) return;
		for (UUID id : List.copyOf(ALLOWED)) passOf(server, id);
	}

	/** The pass for one sleeper alone: what the end of the tick does to him (tests drive it, as no other sleeper's turn comes with it). */
	public static void passOf(MinecraftServer server, UUID id) {
		if (!ALLOWED.remove(id)) return;
		ServerPlayer sleeper = server.getPlayerList().getPlayer(id);
		if (sleeper != null && sleeper.isSleeping() && guard(sleeper) != null) {
			sleeper.sendOverlayMessage(Texts.prefixed(Component.translatable(PatrolTexts.WATCH_SLEEP)));
		}
	}

	/** Whether the sleeper is waiting to be told at the end of the tick. */
	public static boolean waiting(UUID id) {
		return ALLOWED.contains(id);
	}

	/** One sleeper forgotten (tests). */
	public static void forget(UUID id) {
		ALLOWED.remove(id);
	}

	/** The sleepers waiting to be told forgotten (the server stops or starts). */
	public static void forgetAll() {
		ALLOWED.clear();
	}

	/** The guard who keeps the watch for this sleeper (the first the world's player list gives), or null; Overworld only. */
	public static @Nullable ServerPlayer guard(ServerPlayer sleeper) {
		if (!(sleeper.level() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD) return null;
		double reach = Patrol.rules().guardRadius();
		for (ServerPlayer other : level.players()) {
			if (other == sleeper || !other.isAlive() || other.isSleeping() || other.isSpectator() || other.distanceToSqr(sleeper) > reach * reach) continue;
			LoadoutEntry entry = LoadoutService.sounding(other, Patrol.POWER);
			if (entry != null && entry.slot() == PowerSlot.HEAD) return other;
		}
		return null;
	}
}
