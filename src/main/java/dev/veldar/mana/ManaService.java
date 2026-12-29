package dev.veldar.mana;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.ToLongFunction;

import org.jspecify.annotations.Nullable;

import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

import dev.veldar.Veldar;
import dev.veldar.accessory.Accessories;
import dev.veldar.combat.CombatClock;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.data.ManaState;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.power.LoadoutEntry;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.ManaClass;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerGrant;
import dev.veldar.power.PowerKey;
import dev.veldar.power.PowerKind;
import dev.veldar.power.Toggles;
import dev.veldar.rescue.Tocsin;
import dev.veldar.power.table.PowerTables;
import dev.veldar.scheduler.VeldarScheduler;

/**
 * The Ether of every player (docs/MANA_CORE.md, docs/dev/MANA_CORE.md). The server decides, the client only draws: the
 * value lives in the attachment veldar:mana in hundredths (ManaState), the rules in ManaRules, what the client is told in
 * ManaSync.
 * <p>
 * Accrual runs once a second (VeldarScheduler) for online players whose flask or equipped Accumulation amulet has room, at ManaRules.rate; spending,
 * sleep (ManaSleep), death and commands apply at once. A reserve that shrank (a worn piece taken off, an item given away)
 * trims the value to the new capacity and never lifts it. After a death the Ether is half the reserve, rounded up, and the
 * bed warms for 60 seconds. Logging out, a change of world, a portal and the End keep the value; nothing grows offline.
 * A key press pays through cost and spend (PowerDispatcher), the passives through drip (DripService). Server thread only.
 */
public final class ManaService {
	public static final int PASS_PERIOD = 20;
	// «Ложе греет» after a respawn: 60 seconds
	public static final int WARM_TICKS = 1200;

	private static final Identifier AFTER_COPY = Veldar.id("mana_after_attachment_copy");
	private static final Map<UUID, ManaRuntime> RUNTIME = new HashMap<>();
	private static volatile ToLongFunction<MinecraftServer> clock = MinecraftServer::getTickCount;

	private ManaService() {
	}

	public static void init() {
		ServerPlayerEvents.JOIN.register(ManaService::onJoin);
		ServerPlayerEvents.LEAVE.register(player -> {
			ChillService.clear(player);
			RUNTIME.remove(player.getUUID());
		});
		// Fabric copies the copyOnDeath attachments in the default phase of AFTER_RESPAWN; the death rule runs after it
		ServerPlayerEvents.AFTER_RESPAWN.addPhaseOrdering(Event.DEFAULT_PHASE, AFTER_COPY);
		ServerPlayerEvents.AFTER_RESPAWN.register(AFTER_COPY, ManaService::onRespawn);
		ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
			if (entity instanceof ServerPlayer player) ChillService.clear(player);
		});
		// A portal or /tp to another level, next to CooldownService.resync
		ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, origin, destination) -> ManaSync.send(player, false));
		// A worn piece or a held item changed (also an in-place memory change): the reserve may differ now
		ServerEntityEvents.EQUIPMENT_CHANGE.register((entity, slot, previous, current) -> {
			if (entity instanceof ServerPlayer player) refresh(player);
		});
		VeldarScheduler.every(PASS_PERIOD, "mana", ManaService::tickSecond);
		ServerLifecycleEvents.SERVER_STOPPING.register(ManaService::onServerStopping);
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> onServerStopped());
		ServerLifecycleEvents.SERVER_STARTING.register(server -> onServerStopped());
		ManaSleep.init();
		EtherTransfer.init();
		dev.veldar.mana.reserve.ReserveSources.init();
	}

	// ----- The value

	// The runtime of an online player; made on first use for a player who never joined (a fake player of a test)
	static ManaRuntime runtime(ServerPlayer player) {
		return RUNTIME.computeIfAbsent(player.getUUID(), id -> new ManaRuntime());
	}

	static long now(ServerPlayer player) {
		return clock.applyAsLong(player.level().getServer());
	}

	// Replaces the clock of the timings (the tick count by default), for tests; returns the one that was there
	public static ToLongFunction<MinecraftServer> setClock(@Nullable ToLongFunction<MinecraftServer> replacement) {
		ToLongFunction<MinecraftServer> before = clock;
		clock = replacement != null ? replacement : MinecraftServer::getTickCount;
		return before;
	}

	// Flask capacity in hundredths. The personal reserve and its thresholds exclude the belt.
	public static int maxCenti(ServerPlayer player) {
		return (ManaRules.reserve(player) + (Accessories.hasBelt(player) ? Accessories.BELT_CAPACITY_BONUS : 0)) * 100;
	}

	/**
	 * The Ether in hundredths, never above flask capacity. A player who never had a value (first login, or a fake player)
	 * starts with a full flask. A value above capacity reads as the capacity and is trimmed at the next write.
	 */
	public static int centi(ServerPlayer player) {
		ManaState state = player.getAttached(VeldarAttachments.MANA);
		int max = maxCenti(player);
		if (state == null) {
			store(player, max);
			return max;
		}
		return Math.min(state.centi(), max);
	}

	public static boolean isFull(ServerPlayer player) {
		return centi(player) >= maxCenti(player);
	}

	// Whole units, rounded down: what the player is told
	public static int units(int centi) {
		return centi / 100;
	}

	private static void store(ServerPlayer player, int centi) {
		ManaState state = player.getAttached(VeldarAttachments.MANA);
		ManaState next = new ManaState(centi);
		if (!next.equals(state)) player.setAttached(VeldarAttachments.MANA, next);
	}

	// Sets the value (clamped to flask capacity) and tells the client; commands and sleep. Returns the value now
	public static int set(ServerPlayer player, int centi) {
		int value = Math.max(0, Math.min(centi, maxCenti(player)));
		store(player, value);
		ManaRuntime runtime = runtime(player);
		if (value >= maxCenti(player)) runtime.carryTenths = 0;
		ChillService.reconcile(player, runtime, now(player));
		ManaSync.send(player, false);
		return value;
	}

	public static int add(ServerPlayer player, int centi) {
		return set(player, centi(player) + centi);
	}

	/** Adds Ether, accounts for its source, and returns the actual credit in hundredths. */
	public static int credit(ServerPlayer player, int centi, ManaStats.Income source) {
		int before = centi(player);
		int given = Math.min(centi, maxCenti(player) - before);
		if (given <= 0) return 0;
		int credited = set(player, before + given) - before;
		ManaStats.income(player.getUUID(), source, credited);
		return credited;
	}

	public static int fill(ServerPlayer player) {
		return set(player, maxCenti(player));
	}

	/** Ether on hand for a power, including the equipped Accumulation amulet. */
	public static int powerCenti(ServerPlayer player) {
		return centi(player) + Accessories.accumulation(player);
	}

	public static void invalidateAccumulationRefunds(ServerPlayer player) {
		runtime(player).accumulationSession = new Object();
	}

	/** What a payment took from each source, tied to the equip session for any subsequent refund. */
	public static final class Payment {
		private final int flask;
		private final int amulet;
		private final @Nullable Object accumulationSession;

		private Payment(int flask, int amulet, @Nullable Object accumulationSession) {
			this.flask = flask;
			this.amulet = amulet;
			this.accumulationSession = accumulationSession;
		}

		public int total() {
			return flask + amulet;
		}
	}

	private static final Payment FREE = new Payment(0, 0, null);

	/** Named powers use the amulet first. Unnamed payments, such as rites and crafting, use the flask. */
	public static boolean spend(ServerPlayer player, int centi, @Nullable Identifier power) {
		return pay(player, centi, power, power != null) != null;
	}

	/** Recall is accounted for by name and paid from the flask. */
	public static boolean spendFlask(ServerPlayer player, int centi, Identifier id) {
		return pay(player, centi, id, false) != null;
	}

	/** Takes a power payment atomically. Keep the receipt if the action can be cancelled or refused after payment. */
	public static @Nullable Payment payPower(ServerPlayer player, int centi, Identifier power) {
		return pay(player, centi, power, true);
	}

	private static @Nullable Payment pay(ServerPlayer player, int price, @Nullable Identifier id, boolean useAmulet) {
		if (price <= 0) return FREE;
		int flask = centi(player);
		int charge = useAmulet ? Accessories.accumulation(player) : 0;
		ManaRuntime runtime = runtime(player);
		if (flask + charge < price || (id != null && coldBlocksPayment(player, flask + charge))) return null;

		int fromAmulet = Math.min(charge, price);
		int fromFlask = price - fromAmulet;
		if (fromAmulet > 0) Accessories.setAccumulation(player, charge - fromAmulet);
		if (fromFlask > 0) store(player, flask - fromFlask);
		if (id != null) ManaStats.spent(player.getUUID(), id, price);
		ChillService.reconcile(player, runtime, now(player));
		ManaSync.send(player, true);
		return new Payment(fromFlask, fromAmulet, fromAmulet > 0 ? runtime.accumulationSession : null);
	}

	/** Refunds each source up to capacity. Taking the amulet off or dying ends its charged session. */
	public static void refund(ServerPlayer player, Payment payment, Identifier power) {
		if (payment.total() == 0) return;
		ManaStats.refunded(player.getUUID(), power, payment.total());
		if (payment.amulet > 0 && payment.accumulationSession == runtime(player).accumulationSession) {
			Accessories.setAccumulation(player, Accessories.accumulation(player) + payment.amulet);
		}
		add(player, payment.flask);
	}

	/**
	 * Takes the price of a drop of the class П (or a per-second drain) without telling the client at once: the message
	 * is coalesced to one per second (ManaSync.drop). The caller has checked the line; this never goes below 0.
	 */
	static void chargeDrop(ServerPlayer player, int centi, Identifier power) {
		if (centi <= 0) return;
		int now = centi(player);
		int taken = Math.min(centi, now);
		store(player, now - taken);
		ManaStats.spent(player.getUUID(), power, taken);
		ChillService.reconcile(player, runtime(player), now(player));
		ManaSync.drop(player);
	}

	/**
	 * Gives back a drop whose act did not happen (the block a claim refused to let break, after the price was taken): the Ether
	 * returns, never above the reserve, the accounting forgets it and the client is told with the drops, once a second. The caller
	 * took the drop just now; the flag of the power (weak or full) is left as the drop set it.
	 */
	public static void refundDrop(ServerPlayer player, int centi, Identifier power) {
		if (centi <= 0) return;
		int now = centi(player);
		int given = Math.min(centi, maxCenti(player) - now);
		if (given <= 0) return;
		store(player, now + given);
		ManaStats.refunded(player.getUUID(), power, given);
		ChillService.reconcile(player, runtime(player), now(player));
		ManaSync.drop(player);
	}

	// ----- Prices

	/**
	 * What a key press of this grant costs, in whole units: the grant's price times the multiplier of the hook, rounded to
	 * the nearest unit with halves up (docs/MANA_ECONOMY.md, «Подпитка»: 14 -> 12, 11 -> 9; the Тишь's x1,5 comes out rounded
	 * up as it should), at least 1 when the price is above 0, cut to the reserve when above it. A grant without a class,
	 * with a price of 0 or of a class that is paid elsewhere (reaction, drop) is free.
	 */
	public static int cost(ServerPlayer player, PowerGrant grant) {
		ManaClass manaClass = grant.manaClass().orElse(null);
		if (grant.mana() <= 0 || manaClass == null || !manaClass.chargedOnPress()) return 0;
		double multiplied = grant.mana() * ManaHooks.costMultiplier(player, grant);
		int units = Math.max(1, (int) Math.round(multiplied + 1.0E-9));
		return Math.min(units, ManaRules.reserve(player));
	}

	public static int cost(PowerContext ctx) {
		return cost(ctx.player(), ctx.grant());
	}

	/**
	 * What the remainder rule keeps: the larger of the price of the cheapest ready event power of the loadout and the
	 * price of its cheapest paid reaction, with the power that sets it; null when the rule is off or there is nothing to
	 * keep. A work power may not take Ether below it; the line of the drops is not lower than it.
	 */
	public record Remainder(int centi, Identifier power) {
	}

	public static @Nullable Remainder remainder(ServerPlayer player) {
		if (!PowerTables.server().rules().eventReserve()) return null;
		Remainder event = null;
		Remainder reaction = null;
		for (LoadoutEntry entry : LoadoutService.verified(player).entries()) {
			PowerGrant grant = entry.grant();
			boolean tocsin = grant.power().equals(Tocsin.POWER);
			ManaClass manaClass = tocsin ? ManaClass.REACTION : grant.manaClass().orElse(null);
			int mana = tocsin ? Tocsin.etherPrice(grant) : grant.mana();
			if (!entry.sounding() || manaClass == null || mana <= 0) continue;
			if (grant.power().equals(dev.veldar.rumble.Obkop.POWER) && !dev.veldar.rumble.Obkop.available(player)) continue;
			if (manaClass == ManaClass.EVENT && entry.key() != PowerKey.NONE
				&& (!grant.hasCooldown() || CooldownService.ready(player, grant.power()))) {
				int centi = priceCenti(player, grant);
				if (event == null || centi < event.centi()) event = new Remainder(centi, grant.power());
			} else if (manaClass == ManaClass.REACTION) {
				if (entry.power().kind() == PowerKind.TOGGLE && !Toggles.state(player, grant.power())) continue;
				int centi = Math.min(mana, ManaRules.reserve(player)) * 100;
				if (reaction == null || centi < reaction.centi()) reaction = new Remainder(centi, grant.power());
			}
		}
		if (event == null) return reaction;
		return reaction != null && reaction.centi() > event.centi() ? reaction : event;
	}

	private static int priceCenti(ServerPlayer player, PowerGrant grant) {
		return cost(player, grant) * 100;
	}

	/**
	 * Why a work power or an event may not take this many whole units now, or null when it may (nothing is taken here): the
	 * player holds less than the price (lacking), or, for a work power only, paying would leave the Ether under the remainder
	 * rule's floor (the floor is cut to what the reserve can hold above the price). The one place the rule lives: the
	 * dispatcher words the refusal of a key press from it.
	 */
	public record Shortfall(boolean lacking, int floorCenti, @Nullable Remainder remainder) {
	}

	public static @Nullable Shortfall shortfall(ServerPlayer player, PowerGrant grant, int cost) {
		int have = powerCenti(player);
		int price = cost * 100;
		if (cost > 0 && coldBlocksPayment(player, have)) return new Shortfall(true, 0, null);
		if (have < price) return new Shortfall(true, 0, null);
		if (grant.manaClass().orElse(null) != ManaClass.WORK) return null;
		Remainder remainder = remainder(player);
		if (remainder == null) return null;
		int floor = remainderFloor(player, remainder, price);
		return have - price >= floor ? null : new Shortfall(false, floor, remainder);
	}

	public static int remainderFloor(ServerPlayer player, Remainder remainder, int price) {
		int max = maxCenti(player) + (Accessories.hasAccumulation(player) ? Accessories.MAX_ACCUMULATION_CENTI : 0);
		return Math.min(remainder.centi(), Math.max(0, max - price));
	}

	// ----- Drops of the class П: see DripService

	public static DripService.Result drip(ServerPlayer player, Identifier power, String trigger) {
		return DripService.drip(player, power, trigger);
	}

	public static DripService.Result dripPerSecond(ServerPlayer player, Identifier power, double bonus) {
		return DripService.perSecond(player, power, bonus);
	}

	/**
	 * The seam of the road class (Вьюн, 0.3.8): takes up to this many hundredths for the second the trail burns, never
	 * below 0, and exempt from the line and the remainder rule. True when the whole amount was there; false when the
	 * flask ran dry, which is where the trail ends.
	 */
	public static boolean drain(ServerPlayer player, Identifier power, int centi) {
		if (player.isCreative() || player.isSpectator() || centi <= 0) return true;
		if (paidPowerSilent(player)) return false;
		boolean whole = centi(player) >= centi;
		chargeDrop(player, centi, power);
		return whole;
	}

	public static boolean paidPowerSilent(ServerPlayer player) {
		return coldBlocksPayment(player, centi(player));
	}

	public static boolean activePowerSilent(ServerPlayer player) {
		return coldBlocksPayment(player, powerCenti(player));
	}

	private static boolean coldBlocksPayment(ServerPlayer player, int available) {
		return !ChillService.penaltiesSuppressed(player, runtime(player), now(player))
			&& available < 100;
	}

	/**
	 * What a place takes from the flask (the death obelisk's drain, 0.2.7): up to this many hundredths, never below 0, and not a
	 * spend: no price, no remainder rule, no tier, no power in the accounting (ManaStats.spent stays as it was; the loss counts
	 * as drained) and no client message of its own (the drop path coalesces the sync to one a second). The lost Ether is gone,
	 * not refunded. Returns what was really taken; a creative or spectator player loses nothing.
	 */
	public static int leak(ServerPlayer player, int centi) {
		if (player.isCreative() || player.isSpectator() || centi <= 0) return 0;
		int now = centi(player);
		int taken = Math.min(centi, now);
		if (taken <= 0) return 0;
		store(player, now - taken);
		ManaStats.drained(player.getUUID(), taken);
		ChillService.reconcile(player, runtime(player), now(player));
		ManaSync.drop(player);
		return taken;
	}

	// ----- Events and the once-per-second pass

	private static void onJoin(ServerPlayer player) {
		ManaRuntime runtime = new ManaRuntime();
		RUNTIME.put(player.getUUID(), runtime);
		// A first login has no value yet: the flask starts full. A saved one is kept as it was (nothing grows offline)
		centi(player);
		trim(player);
		ChillService.checkSecondWind(player, runtime, false);
		ChillService.reconcile(player, runtime, now(player));
		DripService.markRecompute(runtime);
		ManaSync.send(player, false);
	}

	/**
	 * After a death: half the reserve, rounded up, whatever the Ether was, and the bed warms for 60 seconds. A return
	 * from the End (alive) is no death and keeps the value. The new player's value is Fabric's copy of the old one.
	 */
	private static void onRespawn(ServerPlayer oldPlayer, ServerPlayer player, boolean alive) {
		if (!alive) {
			ManaRuntime runtime = runtime(player);
			int reserve = ManaRules.reserve(player);
			store(player, (reserve + 1) / 2 * 100);
			runtime.carryTenths = 0;
			DripService.markRecompute(runtime);
			warm(player);
		} else {
			ManaSync.send(player, false);
		}
	}

	/** Sixty seconds without cold penalties after a respawn or a successful stage rite. */
	public static void warm(ServerPlayer player) {
		ManaRuntime runtime = runtime(player);
		runtime.warmUntil = now(player) + WARM_TICKS;
		ChillService.reconcile(player, runtime, now(player));
		ManaSync.send(player, false);
	}

	// A change of equipment or memory: the value is cut to a smaller reserve, never raised to a bigger one
	public static void refresh(ServerPlayer player) {
		ManaRuntime runtime = runtime(player);
		if (trim(player) != runtime.sentMax) DripService.markRecompute(runtime);
		ChillService.checkSecondWind(player, runtime, true);
		ChillService.reconcile(player, runtime, now(player));
		ManaSync.ifChanged(player);
	}

	/**
	 * A memory tier rose (MemoryService.bump): the reserve is bigger (+3 per tier), so the client is told the new size at once
	 * and the drip flags are worked out again against the new line. The value itself is not raised.
	 */
	public static void reserveChanged(ServerPlayer player) {
		DripService.markRecompute(runtime(player));
		refresh(player);
	}

	private static int trim(ServerPlayer player) {
		ManaState state = player.getAttached(VeldarAttachments.MANA);
		int max = maxCenti(player);
		if (state != null && state.centi() > max) store(player, max);
		return max;
	}

	public static void tickSecond(MinecraftServer server) {
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			try {
				pass(player);
			} catch (RuntimeException e) {
				Veldar.LOGGER.error("[Veldar] эфир игрока {}: проход упал", player.getPlainTextName(), e);
			}
		}
	}

	public static void pass(ServerPlayer player) {
		ManaRuntime runtime = runtime(player);
		long now = now(player);
		trim(player);
		int centi = centi(player);
		int max = maxCenti(player);
		ManaStats.second(player.getUUID(), CombatClock.inCombat(player), centi >= max);
		int charge = Accessories.accumulation(player);
		boolean canAccumulate = Accessories.hasAccumulation(player) && charge < Accessories.MAX_ACCUMULATION_CENTI;
		if ((centi < max || canAccumulate) && player.isAlive() && !ManaHooks.regenPaused(player)) {
			runtime.carryTenths += ManaRules.rateTenths(player);
			int whole = runtime.carryTenths / 10;
			runtime.carryTenths %= 10;
			int next = Math.min(max, centi + whole);
			int flaskCredit = next - centi;
			int overflow = canAccumulate ? Math.min(whole - flaskCredit, Accessories.MAX_ACCUMULATION_CENTI - charge) : 0;
			if (overflow > 0) Accessories.setAccumulation(player, charge + overflow);
			ManaStats.income(player.getUUID(), ManaStats.Income.REGEN, flaskCredit + overflow);
			centi = next;
			store(player, centi);
			charge += overflow;
		}
		if (centi >= max && (!canAccumulate || charge >= Accessories.MAX_ACCUMULATION_CENTI)) runtime.carryTenths = 0;
		DripService.pass(player, runtime);
		ChillService.checkSecondWind(player, runtime, true);
		ChillService.pass(player, runtime, now);
		ManaSync.afterPass(player, runtime, now);
	}

	// A player's own state forgotten (a fake player of a test); a real one leaves with LEAVE
	public static void forget(ServerPlayer player) {
		ChillService.clear(player);
		RUNTIME.remove(player.getUUID());
		ManaStats.forget(player.getUUID());
	}

	public static void onServerStopping(MinecraftServer server) {
		for (ServerPlayer player : server.getPlayerList().getPlayers()) ChillService.clear(player);
	}

	private static void onServerStopped() {
		RUNTIME.clear();
		ManaStats.clear();
		ManaSleep.clear();
	}
}
