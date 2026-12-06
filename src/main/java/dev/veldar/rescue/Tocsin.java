package dev.veldar.rescue;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.ToLongFunction;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;

import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;

import dev.veldar.Veldar;
import dev.veldar.combat.CombatClock;
import dev.veldar.combat.DamageHooks;
import dev.veldar.combat.HeavyHit;
import dev.veldar.combat.HitSources;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.data.EdgeState;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.power.Ambience;
import dev.veldar.power.LoadoutEntry;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerDef;
import dev.veldar.power.PowerKind;
import dev.veldar.power.Powers;
import dev.veldar.scheduler.VeldarScheduler;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignIds;
import dev.veldar.sign.SignService;
import dev.veldar.text.Cues;
import dev.veldar.text.Cues.Cue;

/**
 * Набат, stage 1 of the Железное Сердце chestplate (docs/powers/iron_heart.md, docs/dev/powers/iron_heart.md): a lethal
 * hit leaves 1 health and puts the wearer «на краю» for forty seconds (twenty when a player struck), time for a friend to
 * lift him or for him to heal the debt off. A passive that is free: it never asks for Ether and never calls a drop.
 * <p>
 * <b>Entering.</b> The first saver of DeathSaves (it runs before the totem, which is not spent). It saves when the chest
 * piece sounds (worn, granted, stage 1 or more: strangers and invalid or blank masters get nothing), the combat clock is not running
 * (the power is silent in combat) and the cooldown is ready; it starts the 20-minute cooldown (15 at memory tier 2, from the
 * table) at once. While the power cools down, or the death is the void, /kill or the debt, the hit kills as usual. The
 * debt starts as the excess of the hit over the health and absorption the player had, up to the cap minus one: the first
 * hit never kills.
 * <p>
 * <b>On the edge</b> (movement down 30% through a transient attribute modifier, no vanilla effect) a hit does not take
 * health: it adds to the debt; a debt that reaches the cap (20) is a death at the next pass. The amount counted is the damage after armor, Resistance and enchantments (the
 * number the hit would have taken from the health), not the raw one: it is the same measure as the excess of the lethal hit
 * and as the heavy-hit rider's, and the debt is collected as that much health. Only the end of the damage chain knows it
 * (observe, at DamageHooks.ORDER_EDGE), so the hit runs its course as in vanilla, hurt flash, armor wear, knockback and the
 * hurt cooldown included, and takes 0. Healing pays the debt: every point healed (LivingEntity.heal: food, Regeneration,
 * potions, the powers) and every point of absorption gained goes into the debt one for one (payWithHeal, payWithAbsorption,
 * the two hooks of LivingEntityMixin), and only what is over the debt reaches the health.
 * <p>
 * <b>Outcomes</b>, checked every two ticks in this order: (a) «Переполнение»: the debt has reached the cap: the player dies,
 * the whole of health and absorption is collected as veldar:debt damage while the edge is still on (the PvP flag of the
 * obelisk is read from it), a totem in the hand may still save him; (b) «Погашен»: the debt is 0: the edge ends, «Долг Ложа»
 * is laid on, the health stays what the healing made it; (1) «Выручка»: another player (not a spectator, not himself on the
 * edge) within 3 blocks has crouched without a break for 2 s: the player stands up with 6 health (4 in PvP, where nothing is
 * forgiven), the debt is forgiven by the smaller of the debt and 20 and the rest is collected, never taking the health below
 * 1; (2) «Срок»: the term ran out: any debt left kills, since the healing went into it (the whole health and absorption is
 * collected; a totem in the hand may still save him, and the edge is not entered again by its own debt); a leave is not an outcome: the edge is paused (see
 * below). After an outcome (not a death) «Долг Ложа» (LodgeDebt) is laid on for ten minutes.
 * <p>
 * <b>Leaving and crashing</b> do not forgive the debt. The term counts only the time the player is in the game: every pass
 * writes the ticks left (EdgeState.remaining), a leave writes them again, drops the rescuer and keeps the debt, the PvP flag
 * and the health 1; a login resumes the edge with a deadline of now plus the ticks left, as they are (the clock stands still while the
 * client has not loaded the world, the game refuses the hit then). A leave past the term or at the cap resumes with 0 left and is collected
 * at the first pass the game allows. A creative or spectator player is released by the first pass as always. A file with no remaining (the old kind) is
 * cleaned up at login: the debt is forgiven and the health is not left under the floor of the rules.
 * <p>
 * <b>Seen and heard.</b> A bell (block.bell.use at volume 3, about 48 blocks) every two seconds with a red dust ring of six
 * blocks on the ground in step with it, no pillar; the rescuer wears «Выручаю», a rescue rings an anvil and
 * throws sparks. What hangs on the player shows in the signs row (SignService, 0.2.5): a bell with the debt on it and the
 * time left on the edge as its ring for the player on the edge, a palm with the two seconds of the crouch as its ring for the
 * rescuer; there is no repeating line on the action bar. The clock is the server tick counter (a seam for tests). Server
 * thread only.
 */
public final class Tocsin {
	public static final Identifier POWER = Veldar.id("tocsin");
	// The pass runs on every second tick: the crouch is looked at at that rate
	public static final int PASS_PERIOD = 2;
	public static final double RING_RADIUS = 6.0;
	public static final int RING_POINTS = 48;
	// How long past the term a collection the game refused is tried again at every look, before the debt is let go
	public static final int COLLECT_RETRY_TICKS = 100;

	// A debt this small is rounding left by fractional healing: it counts as paid
	private static final float DEBT_DUST = 1.0E-3F;

	private static final Identifier SLOW = Veldar.id("tocsin_edge");
	private static volatile ToLongFunction<MinecraftServer> clock = MinecraftServer::getTickCount;

	private Tocsin() {
	}

	public static void init() {
		DeathSaves.register(DeathSaves.ORDER_TOCSIN, "tocsin", Tocsin::save);
		DamageHooks.register(DamageHooks.Stage.AFTER_ARMOR, DamageHooks.ORDER_EDGE, "tocsin_edge", Tocsin::observe);
		ServerPlayerEvents.JOIN.register(Tocsin::onJoin);
		ServerPlayerEvents.LEAVE.register(Tocsin::onLeave);
		VeldarScheduler.every(PASS_PERIOD, "tocsin", server -> {
			for (ServerPlayer player : List.copyOf(server.getPlayerList().getPlayers())) {
				try {
					tick(player);
				} catch (RuntimeException e) {
					Veldar.LOGGER.error("[Veldar] Набат игрока {}: проход упал", player.getPlainTextName(), e);
				}
			}
		});
	}

	// Replaces the clock (the server tick counter by default), for tests; returns the one that was there
	public static ToLongFunction<MinecraftServer> setClock(@Nullable ToLongFunction<MinecraftServer> replacement) {
		ToLongFunction<MinecraftServer> before = clock;
		clock = replacement != null ? replacement : MinecraftServer::getTickCount;
		return before;
	}

	static long now(MinecraftServer server) {
		return clock.applyAsLong(server);
	}

	public static boolean onEdge(ServerPlayer player) {
		return player.getAttached(VeldarAttachments.EDGE) != null;
	}

	public static @Nullable EdgeState edge(ServerPlayer player) {
		return player.getAttached(VeldarAttachments.EDGE);
	}

	// ----- The damage chain: the real numbers of a hit

	/**
	 * The last step of the AFTER_ARMOR chain (DamageHooks.ORDER_EDGE). For a player who is not on the edge it notes what
	 * the hit will take and what the player had, for the death node; for one who is on the edge it turns the hit into debt
	 * and returns 0. The void, /kill and the debt itself go through untouched.
	 */
	private static float observe(LivingEntity victim, DamageSource source, float amount) {
		if (!(victim instanceof ServerPlayer player)) return amount;
		EdgeState edge = player.getAttached(VeldarAttachments.EDGE);
		if (edge == null) {
			VeldarAttachments.runtime(player).noteStrike(amount, player.getHealth() + player.getAbsorptionAmount());
			return amount;
		}
		if (!DeathSaves.saveable(source) || amount <= 0.0F) return amount;
		TocsinRules rules = rules();
		EdgeState next = edge.withDebt(Math.min(rules.debtCap(), edge.debt() + amount));
		// The debt at the cap is a death at the next pass: the term is let run out now, so that a collection the game refuses
		// is tried again for the usual window counted from this moment
		if (next.debt() >= rules.debtCap()) next = next.withDeadline(Math.min(next.deadline(), now(player.level().getServer())));
		player.setAttached(VeldarAttachments.EDGE, next);
		SignService.number(player, SignIds.TOCSIN, Mth.ceil(next.debt()));
		return 0.0F;
	}

	// ----- Healing pays the debt

	// True while the debt is being collected by a hit: what the hit itself brings (a totem's absorption and health) is the
	// player's, not payment for the debt being collected. The server thread only
	private static boolean COLLECTING;

	/**
	 * The heal hook (LivingEntityMixin, heal): what a player on the edge is healed by goes into the debt one for one, and the
	 * rest is returned for the health. Anyone else, a healing of nothing and a debt already at the cap (the death of the next
	 * pass) are returned untouched.
	 */
	public static float payWithHeal(LivingEntity entity, float amount) {
		if (!(entity instanceof ServerPlayer player) || !(amount > 0.0F)) return amount;
		EdgeState edge = player.getAttached(VeldarAttachments.EDGE);
		if (edge == null) return amount;
		return amount - pay(player, edge, amount);
	}

	/**
	 * The absorption hook (LivingEntityMixin, setAbsorptionAmount): of a rise of the absorption (as the game will clamp it) the
	 * debt takes what it can, one for one; a drop (a hit eating the absorption) is not touched. Returns the amount to set.
	 */
	public static float payWithAbsorption(LivingEntity entity, float amount) {
		if (!(entity instanceof ServerPlayer player)) return amount;
		EdgeState edge = player.getAttached(VeldarAttachments.EDGE);
		if (edge == null) return amount;
		float target = Mth.clamp(amount, 0.0F, player.getMaxAbsorption());
		float rise = target - player.getAbsorptionAmount();
		if (!(rise > 0.0F)) return amount;
		float paid = pay(player, edge, rise);
		return paid > 0.0F ? target - paid : amount;
	}

	// Takes up to offered from the debt; returns what was taken. The sign follows. The edge ends at the next pass (debt 0)
	private static float pay(ServerPlayer player, EdgeState edge, float offered) {
		if (COLLECTING) return 0.0F;
		if (edge.debt() >= rules().debtCap()) return 0.0F;
		float paid = Math.min(edge.debt(), offered);
		if (!(paid > 0.0F)) return 0.0F;
		float left = edge.debt() - paid;
		if (left < DEBT_DUST) left = 0.0F;
		EdgeState next = edge.withDebt(left);
		player.setAttached(VeldarAttachments.EDGE, next);
		SignService.number(player, SignIds.TOCSIN, Mth.ceil(next.debt()));
		return paid;
	}

	// ----- Entering the edge

	/** The death saver: true when the player was put on the edge in place of dying. */
	private static boolean save(ServerPlayer player, DamageSource source, float amount) {
		if (onEdge(player)) return false;
		LoadoutEntry entry = LoadoutService.sounding(player, POWER);
		if (entry == null) return false;
		if (CombatClock.silences(player, entry.power())) return false;
		if (!CooldownService.ready(player, POWER)) return false;
		TocsinRules rules = rules();
		long now = now(player.level().getServer());
		boolean pvp = HitSources.byOtherPlayer(source, player);
		// The first hit never kills: the debt it writes stops one short of the cap
		float debt = Math.min(rules.debtCap() - 1.0F, VeldarAttachments.runtime(player).takeStrikeExcess());
		int term = pvp ? rules.pvpEdgeTicks() : rules.edgeTicks();
		// The edge keeps no line schedule any more (the field stays for the saved data): the sign tells debt and time
		EdgeState edge = new EdgeState(debt, pvp, now + term, now + rules.bellTicks(), 0L, Optional.empty(), 0L, term);
		player.setAttached(VeldarAttachments.EDGE, edge);
		player.setHealth(1.0F);
		slow(player, rules);
		CooldownService.start(PowerContext.of(player, entry));
		pulse(player);
		SignService.set(player, SignIds.TOCSIN, term, term, Mth.ceil(debt));
		Veldar.LOGGER.info("[Veldar] Набат: {} на краю, долг {}{}", player.getPlainTextName(), Mth.ceil(debt), pvp ? ", удар игрока" : "");
		return true;
	}

	// ----- The pass

	/** One look at a player: the outcomes of the edge in order, then the bell, the ring and the line when they are due. */
	public static void tick(ServerPlayer player) {
		EdgeState edge = player.getAttached(VeldarAttachments.EDGE);
		if (edge == null || !player.isAlive()) return;
		if (player.isCreative() || player.isSpectator()) {
			// Taken out of the game by an operator: no debt, no penalty
			release(player);
			return;
		}
		TocsinRules rules = rules();
		long now = now(player.level().getServer());
		if (!player.connection.hasClientLoaded()) {
			// The game refuses every hit on a player whose client has not loaded the world (ServerPlayer.isInvulnerableTo, a timeout
			// of 60 ticks): the clock stands still meanwhile, so no term is spent where it cannot be collected
			edge = edge.withDeadline(edge.deadline() + PASS_PERIOD);
			player.setAttached(VeldarAttachments.EDGE, edge);
			return;
		}
		// The ticks left are written at every pass, so that a save of the autosave or of a crash carries them
		int left = (int) Mth.clamp(edge.deadline() - now, 0L, Integer.MAX_VALUE);
		if (edge.remaining() != left) {
			edge = edge.withRemaining(left);
			player.setAttached(VeldarAttachments.EDGE, edge);
		}
		slow(player, rules);
		if (edge.debt() >= rules.debtCap()) {
			// (a) Переполнение: the debt is the cap, the death is now (the edge stays on while it is collected)
			expire(player, edge, rules, now);
			return;
		}
		if (edge.debt() <= 0.0F) {
			paid(player, edge);
			return;
		}
		ServerPlayer rescuer = watchRescuer(player, edge, rules, now);
		edge = player.getAttached(VeldarAttachments.EDGE);
		if (rescuer != null && now - edge.rescueSince() >= rules.rescueTicks()) {
			rescue(player, rescuer, edge, rules);
			return;
		}
		if (now >= edge.deadline()) {
			expire(player, edge, rules, now);
			return;
		}
		if (now >= edge.nextBell()) {
			pulse(player);
			edge = edge.withSchedule(now + rules.bellTicks(), edge.nextLine());
		}
		player.setAttached(VeldarAttachments.EDGE, edge);
	}

	/**
	 * Follows who is crouching beside the player. The rescuer is the same player from the first look to the last: a break
	 * (he stands, goes away, dies, gets on the edge himself) or another player starts the count over. Returns the rescuer
	 * after this look, null when nobody qualifies.
	 */
	private static @Nullable ServerPlayer watchRescuer(ServerPlayer victim, EdgeState edge, TocsinRules rules, long now) {
		ServerPlayer current = edge.rescuer().map(id -> victim.level().getServer().getPlayerList().getPlayer(id))
			.filter(p -> canRescue(victim, p, rules)).orElse(null);
		long since = edge.rescueSince();
		if (current == null) {
			current = nearestRescuer(victim, rules);
			since = now;
		}
		if (current == null) {
			if (edge.rescuer().isPresent()) {
				victim.setAttached(VeldarAttachments.EDGE, edge.withRescuer(Optional.empty(), 0L));
				dropRescueSign(victim, edge.rescuer().get());
			}
			return null;
		}
		if (edge.rescuer().isEmpty() || !edge.rescuer().get().equals(current.getUUID())) {
			edge.rescuer().ifPresent(previous -> dropRescueSign(victim, previous));
			victim.setAttached(VeldarAttachments.EDGE, edge.withRescuer(Optional.of(current.getUUID()), since));
		}
		// «Выручаю»: the palm with the two seconds of the crouch as its ring, set at every look (the same end sends nothing)
		SignService.set(current, SignIds.TOCSIN_RESCUE, rules.rescueTicks(), (int) (since + rules.rescueTicks() - now), Sign.NO_NUMBER);
		return current;
	}

	private static @Nullable ServerPlayer nearestRescuer(ServerPlayer victim, TocsinRules rules) {
		List<ServerPlayer> candidates = new ArrayList<>();
		for (ServerPlayer other : victim.level().players()) {
			if (canRescue(victim, other, rules)) candidates.add(other);
		}
		return candidates.stream().min(Comparator.comparingDouble(victim::distanceToSqr)).orElse(null);
	}

	// Another player in the same world, alive, not a spectator, not himself on the edge, within reach and crouching
	private static boolean canRescue(ServerPlayer victim, ServerPlayer other, TocsinRules rules) {
		return other != victim && other.isAlive() && !other.isSpectator() && other.level() == victim.level() && other.isShiftKeyDown()
			&& other.getAttached(VeldarAttachments.EDGE) == null && victim.distanceToSqr(other) <= rules.rescueRadius() * rules.rescueRadius();
	}

	// ----- The outcomes

	// (b) Погашен: healing and absorption paid the whole debt; the health is what they left
	private static void paid(ServerPlayer player, EdgeState edge) {
		release(player);
		lodge(player, rules());
		Cues.play(player, Cue.DONE);
		Veldar.LOGGER.info("[Veldar] Набат: {} погасил долг на краю", player.getPlainTextName());
	}

	// (1) Выручка
	private static void rescue(ServerPlayer player, ServerPlayer rescuer, EdgeState edge, TocsinRules rules) {
		release(player);
		float standing = edge.pvp() ? rules.pvpRescueHealth() : rules.rescueHealth();
		player.setHealth(Math.max(player.getHealth(), standing));
		float forgiven = edge.pvp() ? 0.0F : Math.min(edge.debt(), rules.forgive());
		collect(player, edge.debt() - forgiven, 1.0F);
		lodge(player, rules);
		ServerLevel level = player.level();
		Ambience.RESCUE.playAt(level, player.position());
		level.sendParticles(ParticleTypes.ELECTRIC_SPARK, player.getX(), player.getY(0.6), player.getZ(), 24, 0.4, 0.5, 0.4, 0.15);
		Cues.play(player, Cue.DONE);
		Cues.play(rescuer, Cue.DONE);
		Veldar.LOGGER.info("[Veldar] Набат: {} выручил {}, долг {}, прощено {}", rescuer.getPlainTextName(), player.getPlainTextName(),
			Mth.ceil(edge.debt()), Mth.ceil(forgiven));
	}

	// (2) Срок, and (a) Переполнение, which is the term over at once
	private static void expire(ServerPlayer player, EdgeState edge, TocsinRules rules, long now) {
		// The edge stays on while the debt is taken (it does not touch veldar:debt). A hit the game refuses, in the few ticks of
		// a dimension change or before the client has loaded the world, is tried again at the next looks instead of forgiven
		boolean collected = collectAll(player);
		if (!collected && now < edge.deadline() + COLLECT_RETRY_TICKS) return;
		release(player);
		Veldar.LOGGER.info("[Veldar] Набат: срок {} вышел, долг {} {}, {}", player.getPlainTextName(), Mth.ceil(edge.debt()),
			collected ? "взыскан" : "не взыскан, игра отказала", player.isAlive() ? "жив" : "погиб");
		if (!player.isAlive()) return;
		lodge(player, rules);
		Cues.play(player, Cue.INTERRUPT);
	}

	// Legacy (a file with no remaining): the player is found on the edge at login and the debt is forgiven, so nobody is left at 1 health
	private static void abandon(ServerPlayer player, String why) {
		TocsinRules rules = rules();
		release(player);
		if (player.isDeadOrDying()) return;
		player.setHealth(Math.max(player.getHealth(), rules.floor()));
		// Laid on quietly: the player is told when the debt is restored at login
		LodgeDebt.apply(player, rules.lodgeCut(), rules.lodgeTicks(), false);
		Veldar.LOGGER.info("[Veldar] Набат: край {} снят ({}), долг прощён", player.getPlainTextName(), why);
	}

	/**
	 * Leaving the game does not end the edge: the debt, the PvP flag and the health 1 stay, the rescuer is dropped, and the
	 * ticks of the term left are written (the term counts only online time). A player who died on the edge (the void, /kill)
	 * and leaves from the death screen is dead and stays dead: the edge is taken off.
	 */
	private static void onLeave(ServerPlayer player) {
		EdgeState edge = edge(player);
		if (edge == null) return;
		if (player.isDeadOrDying()) {
			release(player);
			return;
		}
		long now = now(player.level().getServer());
		edge.rescuer().ifPresent(rescuer -> dropRescueSign(player, rescuer));
		SignService.remove(player, SignIds.TOCSIN);
		int left = (int) Mth.clamp(edge.deadline() - now, 0L, Integer.MAX_VALUE);
		player.setAttached(VeldarAttachments.EDGE, edge.withRescuer(Optional.empty(), 0L).withRemaining(left));
		Veldar.LOGGER.info("[Veldar] Набат: {} вышел на краю, долг {}, осталось {} тиков срока", player.getPlainTextName(), Mth.ceil(edge.debt()), left);
	}

	/**
	 * An edge in the player's file at login (he left on it, or the server crashed) goes on: the deadline is made from the
	 * ticks left, as they are. A file with no remaining is the old kind and is cleaned up.
	 */
	private static void onJoin(ServerPlayer player) {
		EdgeState edge = edge(player);
		if (edge == null) return;
		if (player.isDeadOrDying()) {
			release(player);
			return;
		}
		if (edge.remaining() == EdgeState.NO_REMAINING) {
			abandon(player, "край найден при входе, срок не записан");
			return;
		}
		TocsinRules rules = rules();
		long now = now(player.level().getServer());
		int left = edge.remaining();
		player.setAttached(VeldarAttachments.EDGE, new EdgeState(edge.debt(), edge.pvp(), now + left, now + rules.bellTicks(), 0L, Optional.empty(), 0L, left));
		slow(player, rules);
		pulse(player);
		int term = edge.pvp() ? rules.pvpEdgeTicks() : rules.edgeTicks();
		SignService.set(player, SignIds.TOCSIN, Math.max(term, left), left, Mth.ceil(edge.debt()));
		Veldar.LOGGER.info("[Veldar] Набат: {} вернулся на край, долг {}, срок {} тиков", player.getPlainTextName(), Mth.ceil(edge.debt()), left);
	}

	/** Takes the edge off with no outcome: the attachment, the signs and the slowdown. The health and the debt of the Lodge stay as they are. */
	public static void release(ServerPlayer player) {
		EdgeState edge = player.getAttached(VeldarAttachments.EDGE);
		player.removeAttached(VeldarAttachments.EDGE);
		SignService.remove(player, SignIds.TOCSIN);
		if (edge != null) edge.rescuer().ifPresent(rescuer -> dropRescueSign(player, rescuer));
		AttributeInstance speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
		if (speed != null && speed.hasModifier(SLOW)) speed.removeModifier(SLOW);
	}

	private static void lodge(ServerPlayer player, TocsinRules rules) {
		LodgeDebt.apply(player, rules.lodgeCut(), rules.lodgeTicks(), true);
	}

	/**
	 * Collects what is left of the debt at the term or at the cap: the whole of health and absorption, so any debt is a death
	 * (the healing went into the debt, nothing is left to pay it with). A hair over the sum, so that float rounding never leaves
	 * a sliver of health. False when the game refused the hit (see collect).
	 */
	private static boolean collectAll(ServerPlayer player) {
		ServerLevel level = player.level();
		COLLECTING = true;
		try {
			return player.hurtServer(level, DebtDamage.debt(level), player.getHealth() + player.getAbsorptionAmount() + 1.0F);
		} finally {
			COLLECTING = false;
		}
	}

	/**
	 * Collects debt as damage of the type veldar:debt, never taking the health below floor: with a floor of 0 the whole sum
	 * is taken and a player who has no more than that dies. The absorption hearts are life too: the damage eats them first,
	 * so they count with the health above the floor (counted without them, the clamp would leave a player with any absorption
	 * alive past a debt of any size). False when the game refused the hit (a player changing dimension or whose client has
	 * not loaded the world, a listener of another mod), true when it was dealt or there was nothing to take.
	 */
	private static boolean collect(ServerPlayer player, float debt, float floor) {
		float take = Math.min(debt, Math.max(0.0F, player.getHealth() - floor) + player.getAbsorptionAmount());
		if (take <= 0.0F) return true;
		ServerLevel level = player.level();
		COLLECTING = true;
		try {
			return player.hurtServer(level, DebtDamage.debt(level), take);
		} finally {
			COLLECTING = false;
		}
	}

	// The movement down by the rules' fraction, one modifier with its own id (added once, kept through dimension changes)
	private static void slow(ServerPlayer player, TocsinRules rules) {
		AttributeInstance speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
		if (speed != null && !speed.hasModifier(SLOW)) {
			speed.addOrUpdateTransientModifier(new AttributeModifier(SLOW, -rules.slow(), AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
		}
	}

	// ----- Seen and heard

	// The palm comes off the player who was crouching beside the one on the edge (he stood up, went away, or the edge ended)
	private static void dropRescueSign(ServerPlayer near, java.util.UUID rescuer) {
		ServerPlayer player = near.level().getServer().getPlayerList().getPlayer(rescuer);
		if (player != null) SignService.remove(player, SignIds.TOCSIN_RESCUE);
	}

	// The bell and the ring, in step; heard by whoever is within the sound's range
	static void pulse(ServerPlayer player) {
		ServerLevel level = player.level();
		Ambience.TOCSIN_BELL.playAt(level, player.position());
		DustParticleOptions dust = new DustParticleOptions(HeavyHit.DUST_COLOR, 1.2F);
		for (int i = 0; i < RING_POINTS; i++) {
			double angle = Math.PI * 2.0 * i / RING_POINTS;
			double x = player.getX() + Math.cos(angle) * RING_RADIUS;
			double z = player.getZ() + Math.sin(angle) * RING_RADIUS;
			level.sendParticles(dust, x, groundY(level, x, player.getY(), z), z, 2, 0.15, 0.02, 0.15, 0.0);
		}
	}

	// The top of the ground in the column near the player's height: the ring lies on the terrain, not in the air or in the rock
	private static double groundY(ServerLevel level, double x, double y, double z) {
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(Mth.floor(x), Mth.floor(y) + 1, Mth.floor(z));
		for (int i = 0; i < 6; i++, pos.move(0, -1, 0)) {
			if (!level.hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) break;
			BlockState state = level.getBlockState(pos);
			VoxelShape shape = state.getCollisionShape(level, pos);
			if (!shape.isEmpty()) return pos.getY() + shape.max(Direction.Axis.Y) + 0.1;
		}
		return y + 0.1;
	}

	// The numbers of the power in the table now; the documented ones when the table has no file for it
	private static TocsinRules rules() {
		return TocsinRules.of(Powers.def(POWER).orElseGet(() -> new PowerDef(POWER, PowerKind.PASSIVE, Map.of())));
	}
}
