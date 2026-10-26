package dev.veldar.windfall;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.ToLongFunction;

import org.jspecify.annotations.Nullable;

import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

import dev.veldar.Veldar;
import dev.veldar.combat.CanAffect;
import dev.veldar.combat.DamageHooks;
import dev.veldar.combat.HitSources;
import dev.veldar.power.Ambience;
import dev.veldar.power.EffectResult;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.Notice;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerDef;
import dev.veldar.power.PowerEffects;
import dev.veldar.power.PowerKind;
import dev.veldar.power.Powers;
import dev.veldar.scheduler.VeldarScheduler;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignIds;
import dev.veldar.sign.SignService;

/**
 * Берсерк, stage 1 of the Бурелом axe (plan step 0.2.11, written after the streams were merged; docs/powers/windfall.md). It took
 * the place of the Подруб, whose code waits in Undercut for the axe's skill «Рубка целиком» (0.3.16). X with the axe in the main
 * hand: the dispatcher checks that, takes the 3 Ether and starts the 20 s lock.
 * <ul>
 * <li><b>The rage.</b> One per player, in server memory, for 200 ticks (10 s) from the press. It ends at its time, or when the
 * player dies or leaves; a change of world keeps it.</li>
 * <li><b>What it gives.</b> While the axe sounds in the main hand (LoadoutService.sounding): the attack speed is higher by a
 * quarter (a transient ADD_MULTIPLIED_TOTAL modifier on ATTACK_SPEED, put on and taken off every tick as the axe comes and
 * goes), and a melee blow of the player (a player attack type, the player both the cause and the direct entity) does 30% more to
 * an enemy (CanAffect.enemy: never a boss, a villager, an animal or a player). Another weapon in the hand gets neither.</li>
 * <li><b>What it costs.</b> For the whole 10 s, axe in the hand or not: every hit HitSources.mobSourced lets through (a mob's
 * blow, a projectile a mob shot, an explosion nobody on the player side caused, a creeper's and a fireball's included) does 40%
 * more to the raging player. A player's hit, a fall, fire or lava is not touched; a player in creative or spectator mode is not
 * touched either.</li>
 * <li><b>The chain.</b> Both are hooks of DamageHooks after armor at ORDER_BONUS: they multiply with the other raises (a dried
 * mob, a marked one), come after the heavy-hit rider of the Железное Сердце (which cuts the hit first) and before the ceilings
 * and the Набат edge.</li>
 * <li><b>The tell.</b> A ring of resin dust at the feet and a short roar at the press (about 16 blocks), then an angry puff over
 * the head every half second, seen by everyone round. The sign «Ярость» with the 10 s as its ring.</li>
 * </ul>
 * The clock is the server tick counter (a seam for tests). Server thread only.
 */
public final class Berserk {
	public static final Identifier POWER = Veldar.id("berserk");
	// The modifier of the attack speed, one per player
	public static final Identifier SPEED = Veldar.id("berserk_speed");
	// The dust colour of the Бурелом (docs/MASTER_POWERS.md): resin
	public static final int RESIN = 0x7A5C34;
	// «Берсерк: ярость на N с.» (action bar, with the mod prefix)
	public static final String RAGE = "veldar.berserk.rage";

	// The end tick of each player's rage
	private static final Map<UUID, Long> RAGES = new HashMap<>();
	private static volatile ToLongFunction<MinecraftServer> clock = MinecraftServer::getTickCount;

	private Berserk() {
	}

	public static void init() {
		PowerEffects.register(POWER, Berserk::press);
		DamageHooks.register(DamageHooks.Stage.AFTER_ARMOR, DamageHooks.ORDER_BONUS, "berserk_blow", Berserk::blow);
		DamageHooks.register(DamageHooks.Stage.AFTER_ARMOR, DamageHooks.ORDER_BONUS, "berserk_price", Berserk::price);
		VeldarScheduler.every(1, "berserk", Berserk::pass);
		ServerPlayerEvents.LEAVE.register(Berserk::end);
		ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
			if (entity instanceof ServerPlayer player) end(player);
		});
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> forgetAll());
		ServerLifecycleEvents.SERVER_STARTING.register(server -> forgetAll());
	}

	// Replaces the clock (the server tick counter by default), for tests; returns the one that was there
	public static ToLongFunction<MinecraftServer> setClock(@Nullable ToLongFunction<MinecraftServer> replacement) {
		ToLongFunction<MinecraftServer> before = clock;
		clock = replacement != null ? replacement : MinecraftServer::getTickCount;
		return before;
	}

	private static long now(MinecraftServer server) {
		return clock.applyAsLong(server);
	}

	// The numbers of the power in the table now; the documented ones when the table has no file for it
	static BerserkRules rules() {
		return BerserkRules.of(Powers.def(POWER).orElseGet(() -> new PowerDef(POWER, PowerKind.ACTIVE, Map.of())));
	}

	// ----- The press

	/** The effect of X: the rage starts (or starts over) and the notice says for how long. Always succeeds. */
	private static EffectResult press(PowerContext ctx) {
		int ticks = start(ctx.player());
		Component text = Component.translatable(RAGE, Math.max(1, Math.round(ticks / 20.0F)));
		return EffectResult.success(Notice.actionBar(text.copy().withStyle(ChatFormatting.GRAY)));
	}

	/** Starts the player's rage for the power's time and returns that time in ticks. */
	public static int start(ServerPlayer player) {
		BerserkRules rules = rules();
		RAGES.put(player.getUUID(), now(player.level().getServer()) + rules.ticks());
		hold(player, rules, armed(player));
		SignService.set(player, SignIds.BERSERK, rules.ticks(), rules.ticks(), Sign.NO_NUMBER);
		tellPress(player.level(), player);
		return rules.ticks();
	}

	// ----- Every tick

	/**
	 * A rage whose time is up, or whose player is gone or dead, ends; the others put the speed on or take it off as the axe is
	 * in the hand or not, and puff now and then.
	 */
	public static void pass(MinecraftServer server) {
		if (RAGES.isEmpty()) return;
		long now = now(server);
		BerserkRules rules = rules();
		for (Map.Entry<UUID, Long> rage : List.copyOf(RAGES.entrySet())) {
			ServerPlayer player = server.getPlayerList().getPlayer(rage.getKey());
			if (player == null) {
				RAGES.remove(rage.getKey());
				continue;
			}
			if (now >= rage.getValue() || !player.isAlive()) {
				end(player);
				continue;
			}
			hold(player, rules, armed(player));
			tellTick(player.level(), player, rage.getValue() - now);
		}
	}

	// The speed modifier is on exactly while the axe sounds in the hand
	private static void hold(ServerPlayer player, BerserkRules rules, boolean armed) {
		AttributeInstance speed = player.getAttribute(Attributes.ATTACK_SPEED);
		if (speed == null) return;
		if (armed && rules.attackSpeed() > 0.0) {
			AttributeModifier current = speed.getModifier(SPEED);
			if (current == null || current.amount() != rules.attackSpeed()) {
				speed.addOrUpdateTransientModifier(new AttributeModifier(SPEED, rules.attackSpeed(), AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
			}
		} else if (speed.hasModifier(SPEED)) {
			speed.removeModifier(SPEED);
		}
	}

	/** The rage is over (its time, a death, leaving; tests): the speed and the sign come off. */
	public static void end(ServerPlayer player) {
		RAGES.remove(player.getUUID());
		AttributeInstance speed = player.getAttribute(Attributes.ATTACK_SPEED);
		if (speed != null) speed.removeModifier(SPEED);
		SignService.remove(player, SignIds.BERSERK);
	}

	// ----- The damage chain

	// AFTER_ARMOR, the bonus place: a melee blow of a raging player with the axe in the hand does more to an enemy mob
	static float blow(LivingEntity victim, DamageSource source, float amount) {
		if (RAGES.isEmpty() || amount <= 0.0F || !CanAffect.enemy(victim)) return amount;
		if (!source.is(DamageTypeTags.IS_PLAYER_ATTACK) || !(source.getEntity() instanceof ServerPlayer player) || source.getDirectEntity() != player) return amount;
		if (!raging(player) || !armed(player)) return amount;
		return amount * (float) (1.0 + rules().damageBonus());
	}

	// AFTER_ARMOR, the bonus place: a mob's hit on a raging player does more, axe in the hand or not
	static float price(LivingEntity victim, DamageSource source, float amount) {
		if (RAGES.isEmpty() || amount <= 0.0F || !(victim instanceof ServerPlayer player) || player.isCreative() || player.isSpectator()) return amount;
		if (!raging(player) || !HitSources.mobSourced(source)) return amount;
		return amount * (float) (1.0 + rules().damageTaken());
	}

	private static boolean armed(ServerPlayer player) {
		return LoadoutService.sounding(player, POWER) != null;
	}

	// ----- The tell

	// At the press: a ring of resin dust at the feet and the roar
	private static void tellPress(ServerLevel level, ServerPlayer player) {
		DustParticleOptions dust = new DustParticleOptions(RESIN, 1.0F);
		int points = 24;
		for (int i = 0; i < points; i++) {
			double angle = i * Math.PI * 2.0 / points;
			level.sendParticles(dust, player.getX() + Math.cos(angle) * 1.2, player.getY() + 0.1, player.getZ() + Math.sin(angle) * 1.2, 1, 0.0, 0.0, 0.0, 0.0);
		}
		level.sendParticles(ParticleTypes.ANGRY_VILLAGER, player.getX(), player.getY() + player.getBbHeight() + 0.4, player.getZ(), 1, 0.0, 0.0, 0.0, 0.0);
		Ambience.BERSERK_ROAR.playAt(level, player.position());
	}

	// Every ten ticks of the rage: an angry puff over the head and a little resin dust round the body
	private static void tellTick(ServerLevel level, ServerPlayer player, long left) {
		if (left % 10 != 0) return;
		level.sendParticles(ParticleTypes.ANGRY_VILLAGER, player.getX(), player.getY() + player.getBbHeight() + 0.4, player.getZ(), 1, 0.2, 0.0, 0.2, 0.0);
		level.sendParticles(new DustParticleOptions(RESIN, 0.8F), player.getX(), player.getY(0.6), player.getZ(), 3, 0.3, 0.3, 0.3, 0.0);
	}

	// ----- Tests

	/** Whether the player's rage runs now. */
	public static boolean raging(ServerPlayer player) {
		Long end = RAGES.get(player.getUUID());
		return end != null && now(player.level().getServer()) < end;
	}

	/** The tick the player's rage ends; 0 if there is none. */
	public static long endTick(UUID player) {
		Long end = RAGES.get(player);
		return end == null ? 0L : end;
	}

	public static int rages() {
		return RAGES.size();
	}

	/** Every rage forgotten (the server stops or starts; tests). The modifiers are transient and the signs go by themselves. */
	public static void forgetAll() {
		RAGES.clear();
	}
}
