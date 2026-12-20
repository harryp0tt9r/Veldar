package dev.veldar.sensitive;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import dev.veldar.fx.Mote;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** One server-simulated projectile with a particle shell and a swept collision step. */
final class FolderBolt {
	private static final Map<ServerLevel, List<FolderBolt>> ACTIVE = new HashMap<>();
	private static final int LIFETIME = 34;
	private static final float DAMAGE = 5;
	private final SensitiveMob owner;
	private final Vec3 velocity;
	private Vec3 position;
	private int age;

	private FolderBolt(SensitiveMob owner, Vec3 position, Vec3 direction) {
		this.owner = owner;
		this.position = position;
		velocity = direction.scale(.70);
	}

	static void register() {
		ServerTickEvents.END_LEVEL_TICK.register(level -> {
			var flights = ACTIVE.get(level);
			if (flights != null) {
				// Damage hooks can start new flights. Iterate the old batch only.
				ACTIVE.remove(level);
				for (var flight : flights) {
					if (flight.advance(level)) add(level, flight);
				}
			}
		});
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> ACTIVE.keySet().removeIf(level -> level.getServer() == server));
	}

	static void launch(ServerLevel level, SensitiveMob owner, Vec3 position, Vec3 direction) {
		if (direction.lengthSqr() > .99) add(level, new FolderBolt(owner, position, direction));
	}

	private static void add(ServerLevel level, FolderBolt flight) {
		ACTIVE.computeIfAbsent(level, unused -> new ArrayList<>()).add(flight);
	}

	private boolean advance(ServerLevel level) {
		Vec3 end = position.add(velocity);
		if (!level.hasChunkAt(BlockPos.containing(end))) return false;
		var wall = level.clipIncludingBorder(new ClipContext(position, end, ClipContext.Block.COLLIDER,
			ClipContext.Fluid.NONE, owner));
		Vec3 limit = wall.getLocation();
		double radius = .17 + age * .004;
		LivingEntity nearest = null;
		double nearestDistance = position.distanceToSqr(limit);
		for (var entity : level.getEntitiesOfClass(LivingEntity.class, new AABB(position, limit).inflate(radius),
				entity -> entity != owner && entity.isPickable() && owner.canAttack(entity))) {
			var bounds = entity.getBoundingBox().inflate(radius);
			var contact = bounds.contains(position) ? position : bounds.clip(position, limit).orElse(null);
			if (contact == null || position.distanceToSqr(contact) >= nearestDistance) continue;
			// Inflation must not let the shell touch a target through the side of a wall.
			var box = entity.getBoundingBox();
			Vec3 point = new Vec3(Math.clamp(contact.x, box.minX, box.maxX),
				Math.clamp(contact.y, box.minY, box.maxY), Math.clamp(contact.z, box.minZ, box.maxZ));
			if (level.clipIncludingBorder(new ClipContext(contact, point, ClipContext.Block.COLLIDER,
					ClipContext.Fluid.NONE, owner)).getType() != HitResult.Type.MISS) continue;
			nearest = entity;
			nearestDistance = position.distanceToSqr(contact);
		}
		if (nearest != null) {
			var source = new BoltDamage(owner, position);
			if (nearest.hurtServer(level, source, DAMAGE)) nearest.knockback(.65, -velocity.x, -velocity.z, source, 0);
			return false;
		}
		if (wall.getType() != HitResult.Type.MISS) return false;
		var core = Mote.Shape.ETHER_BOLT.of(0xe1e5e2, 1.85F + age * .028F);
		level.sendParticles(core, position.x, position.y, position.z, 0, velocity.x, velocity.y, velocity.z, 1);
		level.sendParticles(Mote.Shape.ETHER_TRAIL.of(0x858d89, .7F), position.x, position.y, position.z, 2,
			radius * .3, radius * .3, radius * .3, .01);
		position = end;
		return ++age < LIFETIME;
	}
	// Keep both the caster and the direction used by a shield at the point of impact.
	private static final class BoltDamage extends DamageSource {
		private final Vec3 origin;

		BoltDamage(SensitiveMob owner, Vec3 origin) {
			super(owner.damageSources().mobProjectile(null, owner).typeHolder(), null, owner);
			this.origin = origin;
		}

		@Override
		public Vec3 getSourcePosition() {
			return origin;
		}

		@Override
		public Vec3 sourcePositionRaw() {
			return origin;
		}
	}

}
