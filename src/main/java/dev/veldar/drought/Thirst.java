package dev.veldar.drought;

import java.util.List;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import dev.veldar.Veldar;
import dev.veldar.combat.CanAffect;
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
	static final ResourceKey<DamageType> DAMAGE = ResourceKey.create(Registries.DAMAGE_TYPE, POWER);
	private static final DustParticleOptions ASH = new DustParticleOptions(Drought.ASH, 1.65F);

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
		float damage = rules.param("damage_per_stack", 1.5F) * stacks;
		if (!Float.isFinite(damage) || damage <= 0) return EffectResult.refused(Notice.cue(Cue.REFUSE));

		ServerLevel level = player.level();
		Vec3 center = mob.getBoundingBox().getCenter();
		float radius = Math.max(0, rules.param("burst_radius", 4F));
		int neighbors = Math.max(1, Math.round(rules.param("max_targets", 4F))) - 1;
		List<Mob> nearby = neighbors(player, mob, center, radius, neighbors);
		// Credit the caster without presenting this damage as a direct sword swing to Drought.
		DamageSource source = new DamageSource(level.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(DAMAGE), null, player);
		// The center must accept the damage before any neighbor is hit or any Ether is spent.
		if (!Drought.consumeForDamage(level, mob, source, damage)) return EffectResult.refused(Notice.cue(Cue.REFUSE));
		tell(level, center, radius);
		for (Mob other : nearby) {
			if (!other.isAlive()) continue;
			Vec3 impact = other.getBoundingBox().getCenter();
			if (other.hurtServer(level, source, damage)) puff(level, impact, 16);
		}
		return EffectResult.success();
	}

	private static List<Mob> neighbors(ServerPlayer player, Mob center, Vec3 from, float radius, int limit) {
		if (limit == 0 || radius == 0) return List.of();
		ServerLevel level = player.level();
		return Drought.ashTargets(level, center, radius, mob -> CanAffect.offensive(player, mob)
			&& level.clipIncludingBorder(new ClipContext(from, mob.getBoundingBox().getCenter(), ClipContext.Block.COLLIDER,
				ClipContext.Fluid.NONE, center)).getType() == HitResult.Type.MISS)
			.stream().limit(limit).toList();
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

	private static void tell(ServerLevel level, Vec3 center, float radius) {
		puff(level, center, 26);
		for (int point = 0; point < 16; point++) {
			double angle = point * Math.PI / 8;
			double x = Math.cos(angle) * radius * 0.65;
			double z = Math.sin(angle) * radius * 0.65;
			// A low ring around the impact plus a denser puff on each mob hit.
			level.sendParticles(ASH, center.x + x, center.y - 0.35, center.z + z, 2, 0.14, 0.14, 0.14, 0);
		}
		Ambience.DROUGHT_WHEEZE.playAt(level, center, 3.75F, 0.9F);
	}

	private static void puff(ServerLevel level, Vec3 at, int count) {
		level.sendParticles(ASH, at.x, at.y, at.z, count, 0.36, 0.48, 0.36, 0);
		level.sendParticles(ParticleTypes.LARGE_SMOKE, at.x, at.y + 0.15, at.z, 7, 0.35, 0.35, 0.35, 0.015);
	}
}
