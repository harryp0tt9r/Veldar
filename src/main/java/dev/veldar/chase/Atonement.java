package dev.veldar.chase;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.npc.villager.AbstractVillager;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;
import dev.veldar.combat.Bulwark;
import dev.veldar.combat.CanAffect;
import dev.veldar.mana.ManaService;
import dev.veldar.power.LoadoutEntry;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerSlot;
import dev.veldar.power.Toggles;
import dev.veldar.scheduler.VeldarScheduler;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignService;

public final class Atonement {
	public static final Identifier POWER = Veldar.id("atonement");
	private static final Identifier FIELD = POWER.withSuffix("_field");
	private static final Identifier REFUSED = POWER.withSuffix("_refused");
	private static final int CHARGE_TTL = 100;
	private static final int FIELD_TICKS = 60;
	private static final double RADIUS = 3;
	private static final double PROTECTED_RANGE = 8;
	private static final int DEFLECTION_LIMIT = 4;
	private static final DustParticleOptions GREEN = new DustParticleOptions(0x8DBB8F, 1.45F);
	private static final AttachmentType<Shot> SHOT = AttachmentRegistry.create(Veldar.id("atonement_shot"));
	private static final AttachmentType<Boolean> DEFLECTED = AttachmentRegistry.create(Veldar.id("atonement_deflected"));
	private static final Map<UUID, Field> FIELDS = new HashMap<>();
	private static final Map<UUID, Long> LOCKS = new HashMap<>();

	private record Shot(ServerPlayer owner, UUID bow, ServerLevel level, long end) {
	}

	private record Field(ServerPlayer owner, UUID bow, ServerLevel level, Vec3 point, long end) {
	}

	private Atonement() {
	}

	public static void init() {
		VeldarScheduler.every(1, "atonement", Atonement::tick);
		ServerPlayerEvents.LEAVE.register(Atonement::forget);
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
			FIELDS.clear();
			LOCKS.clear();
		});
	}

	public static void tag(LivingEntity shooter, ItemStack weapon, Projectile projectile) {
		if (!(shooter instanceof ServerPlayer owner) || !(projectile instanceof AbstractArrow arrow)
			|| !Toggles.state(owner, POWER)) return;
		ArtifactData artifact = Artifacts.data(weapon);
		if (artifact == null || liveBow(owner, artifact.instance()) == null) return;
		ServerLevel level = owner.level();
		arrow.setAttached(SHOT, new Shot(owner, artifact.instance(), level, level.getGameTime() + CHARGE_TTL));
	}

	private static @Nullable LoadoutEntry liveBow(ServerPlayer owner, UUID bow) {
		LoadoutEntry entry = LoadoutService.sounding(owner, POWER);
		return entry != null && entry.slot() == PowerSlot.MAINHAND && entry.instance().equals(bow) ? entry : null;
	}

	/** Consume the delivery mark at the first impact, even when this impact cannot make a field. */
	public static void impact(AbstractArrow arrow, Vec3 at, @Nullable Entity direct) {
		Shot shot = arrow.removeAttached(SHOT);
		if (shot == null || direct instanceof ServerPlayer) return;
		ServerPlayer owner = shot.owner();
		ServerLevel level = shot.level();
		long now = level.getGameTime();
		if (arrow.getOwner() != owner || arrow.level() != level || owner.level() != level || !owner.isAlive()
			|| owner.isRemoved() || owner.isSpectator() || now >= shot.end() || !Toggles.state(owner, POWER)
			|| LOCKS.getOrDefault(owner.getUUID(), Long.MIN_VALUE) > now || !level.hasChunkAt(BlockPos.containing(at))) return;
		LoadoutEntry entry = liveBow(owner, shot.bow());
		if (entry == null) return;
		int price = Math.max(1, entry.grant().mana()) * 100;
		if (!ManaService.spend(owner, price, POWER)) {
			SignService.set(owner, REFUSED, 30, 30, Sign.NO_NUMBER);
			return;
		}
		int pause = Math.max(1, Math.round(entry.power().param("pause_ticks", 10)));
		LOCKS.put(owner.getUUID(), now + pause);
		Field field = new Field(owner, shot.bow(), level, at, now + FIELD_TICKS);
		FIELDS.put(owner.getUUID(), field);
		paint(field);
		SignService.set(owner, FIELD, FIELD_TICKS, FIELD_TICKS, Sign.NO_NUMBER);
	}

	private static void tick(MinecraftServer server) {
		FIELDS.values().removeIf(field -> {
			ServerPlayer owner = field.owner();
			ServerLevel level = field.level();
			if (!owner.isAlive() || owner.isRemoved() || owner.level() != level || level.getGameTime() >= field.end()
				|| !Toggles.state(owner, POWER) || liveBow(owner, field.bow()) == null) {
				SignService.remove(owner, FIELD);
				return true;
			}
			if (!level.hasChunkAt(BlockPos.containing(field.point()))) return false;
			deflect(field);
			if (server.getTickCount() % 5 == 0) paint(field);
			return false;
		});
		if (server.getTickCount() % 20 == 0) LOCKS.values().removeIf(end -> end <= server.overworld().getGameTime());
	}

	private static void deflect(Field field) {
		ServerLevel level = field.level();
		Vec3 center = field.point();
		var protectedEntities = level.getEntitiesOfClass(LivingEntity.class, AABB.ofSize(center, 16, 16, 16),
			entity -> entity.isAlive() && entity.distanceToSqr(center) <= PROTECTED_RANGE * PROTECTED_RANGE
				&& protectedEntity(field.owner(), entity));
		if (protectedEntities.isEmpty()) return;
		AABB area = AABB.ofSize(center, 2 * RADIUS + 6, 2 * RADIUS + 6, 2 * RADIUS + 6);
		int diverted = 0;
		for (Projectile projectile : level.getEntitiesOfClass(Projectile.class, area, Atonement::hostile)) {
			Vec3 movement = projectile.getDeltaMovement();
			Vec3 velocity = movement.normalize();
			Vec3 from = projectile.position();
			double toField = center.subtract(from).dot(velocity);
			if (toField < -RADIUS || toField > movement.length() + RADIUS
				|| from.add(velocity.scale(Math.max(0, toField))).distanceToSqr(center) > RADIUS * RADIUS) continue;
			Vec3 until = from.add(velocity.scale(2 * PROTECTED_RANGE));
			var ray = new AABB(from, until);
			if (!level.hasChunksAt(BlockPos.containing(ray.minX, ray.minY, ray.minZ), BlockPos.containing(ray.maxX, ray.maxY, ray.maxZ))) continue;
			Vec3 unobstructed = level.clipIncludingBorder(new ClipContext(from, until,
				ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, projectile)).getLocation();
			boolean incoming = protectedEntities.stream().anyMatch(target -> target.getBoundingBox().inflate(.2).clip(from, unobstructed).isPresent());
			if (!incoming) continue;
			Vec3 side = new Vec3(-velocity.z, 0, velocity.x).normalize();
			if (side.lengthSqr() == 0) side = Vec3.directionFromRotation(0, field.owner().getYRot());
			if (center.subtract(from).dot(side) >= 0) side = side.reverse();
			projectile.setDeltaMovement(side.scale(Math.max(.45, movement.length() * .8)).add(0, .35, 0));
			projectile.needsSync = true;
			projectile.setAttached(DEFLECTED, true);
			level.sendParticles(GREEN, from.x, from.y, from.z, 14, .24, .24, .24, .025);
			if (++diverted >= DEFLECTION_LIMIT) break;
		}
	}

	private static boolean protectedEntity(ServerPlayer owner, LivingEntity target) {
		return target == owner || target instanceof ServerPlayer ally && Bulwark.allies(owner, ally)
			|| target instanceof AbstractVillager || target instanceof TamableAnimal pet && pet.isTame() && pet.isOwnedBy(owner);
	}

	private static boolean hostile(Projectile projectile) {
		return !projectile.isRemoved() && !projectile.hasAttached(DEFLECTED) && projectile.getOwner() != null
			&& CanAffect.enemy(projectile.getOwner()) && projectile.getDeltaMovement().lengthSqr() > .025;
	}

	private static void paint(Field field) {
		Vec3 center = field.point();
		for (int i = 0; i < 16; i++) {
			double angle = Math.PI * i / 8;
			field.level().sendParticles(GREEN, center.x + RADIUS * Math.cos(angle), center.y + .12,
				center.z + RADIUS * Math.sin(angle), 1, 0, 0, 0, 0);
		}
	}

	private static void forget(ServerPlayer player) {
		FIELDS.remove(player.getUUID());
		LOCKS.remove(player.getUUID());
	}
}
