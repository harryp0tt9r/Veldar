package dev.veldar.drought;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.particles.TrailParticleOption;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

import dev.veldar.Veldar;
import dev.veldar.combat.CanAffect;
import dev.veldar.combat.CombatClock;
import dev.veldar.power.Ambience;
import dev.veldar.power.EffectResult;
import dev.veldar.power.Notice;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerDef;
import dev.veldar.power.PowerEffects;
import dev.veldar.text.Cues.Cue;

/** Жажда, the second stage of the Суховей. The dispatcher takes Ether and starts the cooldown on success. */
public final class Thirst {
	public static final Identifier POWER = Veldar.id("thirst");
	private static final ResourceKey<DamageType> DAMAGE = ResourceKey.create(Registries.DAMAGE_TYPE, POWER);
	private static final int TRAIL_POINTS = 12;
	private static final int TRAIL_TICKS = 12;

	private Thirst() {
	}

	public static void init() {
		PowerEffects.register(POWER, Thirst::press);
	}

	private static EffectResult press(PowerContext ctx) {
		ServerPlayer player = ctx.player();
		PowerDef rules = ctx.power();
		Mob mob = target(player, rules.param("range", 4F));
		if (mob == null) return EffectResult.refused(Notice.cue(Cue.REFUSE));
		int stacks = Drought.activeStacks(mob);
		if (stacks < Math.max(1, Math.round(rules.param("min_stacks", 2F)))) return EffectResult.refused(Notice.cue(Cue.REFUSE));

		FoodData food = player.getFoodData();
		int foodPerStack = Math.max(0, Math.round(rules.param("food_per_stack", 1F)));
		long cost = (long) foodPerStack * stacks;
		if (food.getFoodLevel() < cost) return EffectResult.refused(Notice.cue(Cue.REFUSE));

		ServerLevel level = player.level();
		Vec3 from = mob.getBoundingBox().getCenter();
		float damage = rules.param("damage_per_stack", 1.5F) * stacks;
		// Credit the caster without presenting this damage as a direct sword swing to Drought.
		DamageSource source = new DamageSource(level.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(DAMAGE), null, player);
		// The stacks leave before the hit, so it gets neither the dried bonus nor a death spread.
		if (!Drought.consumeForDamage(level, mob, source, damage)) return EffectResult.refused(Notice.cue(Cue.REFUSE));
		food.setFoodLevel(food.getFoodLevel() - (int) cost);

		float heal = Math.min(rules.param("heal_cap", 5F), rules.param("heal_per_stack", 1F) * stacks);
		if (heal > 0 && !CombatClock.inCombat(player)) player.heal(heal);
		tell(level, player, from);
		return EffectResult.success();
	}

	private static @Nullable Mob target(ServerPlayer player, float range) {
		if (range <= 0) return null;
		Vec3 eye = player.getEyePosition();
		Vec3 end = eye.add(player.getLookAngle().scale(range));
		Vec3 unobstructed = player.level().clipIncludingBorder(
			new ClipContext(eye, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)).getLocation();
		EntityHitResult hit = ProjectileUtil.getEntityHitResult(player, eye, unobstructed, new AABB(eye, unobstructed).inflate(1.0),
			entity -> entity.isPickable() && !entity.isSpectator(), eye.distanceToSqr(unobstructed));
		if (hit != null && hit.getEntity() instanceof Mob mob && mob.isAlive() && CanAffect.offensive(player, mob)) return mob;
		return null;
	}

	private static void tell(ServerLevel level, ServerPlayer player, Vec3 from) {
		double handSide = player.getMainArm() == HumanoidArm.RIGHT ? 0.36 : -0.36;
		Vec3 hand = player.getEyePosition().add(player.getLookAngle().scale(0.55)).add(0.0, -0.5, 0.0)
			.add(Vec3.directionFromRotation(0, player.getYRot() + 90).scale(handSide));
		for (int point = 0; point < TRAIL_POINTS; point++) {
			Vec3 start = from.lerp(hand, (double) point / TRAIL_POINTS);
			Vec3 end = from.lerp(hand, (point + 1.0) / TRAIL_POINTS);
			level.sendParticles(new TrailParticleOption(end, Drought.ASH, TRAIL_TICKS), start.x, start.y, start.z, 1, 0.0, 0.0, 0.0, 0.0);
		}
		Ambience.DROUGHT_WHEEZE.playAt(level, from, 3.75F, 0.9F);
	}
}
