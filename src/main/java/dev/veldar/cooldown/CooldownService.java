package dev.veldar.cooldown;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.UseCooldown;

import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;
import dev.veldar.data.CooldownState;
import dev.veldar.data.MasterRegistry;
import dev.veldar.memory.MemoryRules;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerDef;
import dev.veldar.power.Powers;
import dev.veldar.power.table.PowerRules;
import dev.veldar.power.table.PowerTables;
import dev.veldar.text.Texts;

/**
 * Cooldowns available to non-master grants. The truth is a map in server memory, player UUID -> CooldownState (power id
 * -> end in overworld game time): one cooldown per player and power id, whatever stack carries the power. It survives
 * relog and death within one server run, is never written to disk and is cleared when the server stops. The display
 * copy is the player's vanilla ItemCooldowns on the group veldar:power/<path>, which no stack owns, so the cooldown
 * never blocks drawing the bow, scoping, stripping or digging; resync puts it back on every new player entity and after
 * a level change, when the client starts over with empty cooldowns. Server thread only.
 */
public final class CooldownService {
	private static final Map<UUID, CooldownState> STORE = new HashMap<>();

	private CooldownService() {
	}

	public static void init() {
		ServerPlayerEvents.JOIN.register(CooldownService::resync);
		ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> resync(newPlayer));
		// A portal or /tp to another level: the respawn packet goes out before this event, and the client's new player
		// has no cooldowns
		ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, origin, destination) -> resync(player));
		ServerPlayerEvents.LEAVE.register(player -> prune(player.getUUID(), now(player.level().getServer())));
		// Fired at the end of stopServer, also after a crash in the tick loop: an integrated server reopened in the same
		// JVM starts empty. STARTING is the fallback for a stopServer that threw before its end; the client test pins
		// STOPPED by checking the store between the close and the reopen
		ServerLifecycleEvents.SERVER_STOPPED.register(CooldownService::onServerStopped);
		ServerLifecycleEvents.SERVER_STARTING.register(server -> STORE.clear());
	}

	// The ItemCooldowns group of a power: veldar:power/<path>
	public static Identifier group(Identifier power) {
		return Identifier.fromNamespaceAndPath(power.getNamespace(), "power/" + power.getPath());
	}

	// A stack whose cooldown group is the power's: the client overlay reads the group's percent through it
	public static ItemStack probe(Identifier power) {
		ItemStack stack = new ItemStack(Items.STICK);
		stack.set(DataComponents.USE_COOLDOWN, new UseCooldown(1F, Optional.of(group(power))));
		return stack;
	}

	/**
	 * The only place a cooldown length is computed: the grant's base, shortened by the memory tier of the stack when the
	 * grant is an event (a work power's lock is never cut, PowerGrant.cutByMemoryTier) and the stage is at most 1 (0.2.14: from
	 * stage 2 the power is stronger and the cut is gone), never below the floor; the tier,
	 * the factor and the floor are the numbers of power_rules.json (docs: tier 2 cuts a quarter, all reductions stop at
	 * 60%). Timed grants return at least one tick. Untimed grants return zero.
	 */
	public static int duration(PowerContext ctx) {
		if (!ctx.grant().hasCooldown()) return 0;
		PowerRules rules = PowerTables.server().rules();
		double reduce = 1.0;
		if (ctx.grant().cutByMemoryTier() && MemoryRules.tier(ctx.stack()) >= rules.memoryTier() && stage(ctx) <= 1) reduce *= rules.memoryFactor();
		// 0.7: Подпитка, reduce *= 0.80 while the forge charge lasts
		reduce = Math.max(reduce, rules.cooldownFloor());
		double mult = reduce;
		// 0.7: Огрех, mult *= 1.5 when the forge flaw names ctx.power()
		return Math.max(1, (int) Math.ceil(ctx.grant().cooldownTicks() * mult));
	}

	// The master's stage as the registry has it (the snapshot on the stack loses to it, as in the dispatcher's gate); a player's own
	// artifact has no registry entry and answers with its stage 0, so the cut stands for it
	private static int stage(PowerContext ctx) {
		ArtifactData data = Artifacts.data(ctx.stack());
		if (data == null) return 0;
		return LoadoutService.stage(data, MasterRegistry.get(ctx.player().level().getServer()));
	}

	/**
	 * Starts the power's cooldown for the player: the end goes into the store (expired entries leave it), the display
	 * group into ItemCooldowns with the full length, so the overlay sweeps from full. A grant without a cooldown starts
	 * nothing. Returns the length in ticks.
	 */
	public static int start(PowerContext ctx) {
		if (!ctx.grant().hasCooldown()) return 0;
		ServerPlayer player = ctx.player();
		int ticks = duration(ctx);
		long now = now(player.level().getServer());
		Identifier power = ctx.power().id();
		STORE.put(player.getUUID(), state(player.getUUID()).with(power, now + ticks, now));
		player.getCooldowns().addCooldown(group(power), ticks);
		Veldar.LOGGER.info("[Veldar] {} использовал {} (перезарядка {})", player.getPlainTextName(), power, Texts.duration(ticks).getString());
		return ticks;
	}

	public static boolean ready(ServerPlayer player, Identifier power) {
		return remainingTicks(player, power) == 0;
	}

	public static int remainingTicks(ServerPlayer player, Identifier power) {
		return state(player.getUUID()).remaining(power, now(player.level().getServer()));
	}

	// Every cooldown of the player ends now: the store entry and every display group
	public static void resetAll(ServerPlayer player) {
		CooldownState removed = STORE.remove(player.getUUID());
		Set<Identifier> powers = new LinkedHashSet<>();
		for (PowerDef def : Powers.all()) powers.add(def.id());
		if (removed != null) powers.addAll(removed.endGameTime().keySet());
		for (Identifier power : powers) player.getCooldowns().removeCooldown(group(power));
		Veldar.LOGGER.info("[Veldar] перезарядки игрока {} сброшены", player.getPlainTextName());
	}

	/**
	 * Puts every running cooldown back on the player's display copy with the ticks left; the overlay then sweeps from
	 * full over what is left, since the client learns only a length. Idempotent. Returns how many groups were sent.
	 */
	public static int resync(ServerPlayer player) {
		long now = now(player.level().getServer());
		CooldownState state = prune(player.getUUID(), now);
		Map<Identifier, Integer> running = state.running(now);
		running.forEach((power, ticks) -> player.getCooldowns().addCooldown(group(power), ticks));
		return running.size();
	}

	public static CooldownState state(UUID player) {
		return STORE.getOrDefault(player, CooldownState.EMPTY);
	}

	// Drops the player's expired entries, and the player when nothing runs any more
	private static CooldownState prune(UUID player, long now) {
		CooldownState state = state(player).pruned(now);
		if (state.isEmpty()) {
			STORE.remove(player);
		} else {
			STORE.put(player, state);
		}
		return state;
	}

	// Registered on SERVER_STOPPED: nothing of this run survives into the next (A57)
	public static void onServerStopped(MinecraftServer server) {
		if (!STORE.isEmpty()) Veldar.LOGGER.info("[Veldar] перезарядки забыты: сервер остановлен ({} игроков)", STORE.size());
		STORE.clear();
	}

	// Tests only: the whole store, to put back after a step that clears it
	public static Map<UUID, CooldownState> snapshot() {
		return Map.copyOf(STORE);
	}

	public static void restore(Map<UUID, CooldownState> saved) {
		STORE.clear();
		STORE.putAll(saved);
	}

	/**
	 * The clock of the store (A57). Known limitation: `/tick freeze` stops overworld game time while players and their
	 * ItemCooldowns keep ticking, so the display copy runs out and the client shows the power ready while the store still
	 * holds the full time; nothing resyncs until the next join, respawn or level change. Op-only, accepted for 0.1.
	 */
	private static long now(MinecraftServer server) {
		return server.overworld().getGameTime();
	}
}
