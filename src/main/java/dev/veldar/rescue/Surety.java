package dev.veldar.rescue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

import dev.veldar.fx.VeldarSound;
import dev.veldar.fx.Mote;
import dev.veldar.Veldar;
import dev.veldar.artifact.Artifacts;
import dev.veldar.combat.Bulwark;
import dev.veldar.combat.CombatClock;
import dev.veldar.combat.HitSources;
import dev.veldar.power.EffectResult;
import dev.veldar.power.LoadoutEntry;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerEffect;
import dev.veldar.power.PowerEffects;
import dev.veldar.scheduler.VeldarScheduler;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignService;

public final class Surety implements PowerEffect {
	public static final Identifier POWER = Veldar.id("surety");
	private static final Identifier MARK = POWER.withSuffix("_ward");
	private static final Identifier SAVED = POWER.withSuffix("_saved");
	private static final int DURATION = 6000;
	private static final double REACH = 8;
	private static final double RESCUE_REACH = 64;
	private static final Mote SEAL = Mote.Shape.LINK.of(0xC5694A, 1.25F);
	private static final Map<UUID, Vow> OWNERS = new HashMap<>();
	private static final Map<UUID, Vow> WARDS = new HashMap<>();
	private static final Map<UUID, Grace> GRACE = new HashMap<>();

	private record Vow(ServerPlayer owner, LivingEntity ward, UUID armor, ServerLevel level, long end) {
	}

	private record Grace(LivingEntity ward, long end) {
	}

	private Surety() {
	}

	public static void init() {
		PowerEffects.register(POWER, new Surety());
		DeathSaves.register(DeathSaves.ORDER_SURETY, "surety", Surety::save);
		ServerLivingEntityEvents.ALLOW_DAMAGE.register(Surety::allowDamage);
		ServerEntityEvents.EQUIPMENT_CHANGE.register((entity, slot, previous, current) -> {
			if (slot == EquipmentSlot.CHEST) chestChanged(entity, current);
		});
		ServerPlayerEvents.LEAVE.register(Surety::leaving);
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
			OWNERS.clear();
			WARDS.clear();
			GRACE.clear();
		});
		VeldarScheduler.every(5, "surety", Surety::tick);
	}

	@Override
	public boolean showsPressSign() {
		return true;
	}

	@Override
	public boolean freeUse(PowerContext ctx) {
		return ctx.player().isShiftKeyDown();
	}

	@Override
	public EffectResult apply(PowerContext ctx) {
		ServerPlayer owner = ctx.player();
		Vow current = OWNERS.get(owner.getUUID());
		if (freeUse(ctx)) {
			if (current == null) return EffectResult.refused();
			end(current);
			return EffectResult.success();
		}
		if (current != null || CombatClock.inCombat(owner)) return EffectResult.refused();
		var hit = ProjectileUtil.getHitResultOnViewVector(owner,
			entity -> entity instanceof LivingEntity && entity.isAlive() && !entity.isSpectator(), REACH);
		if (!(hit instanceof EntityHitResult entityHit) || !(entityHit.getEntity() instanceof LivingEntity ward)
			|| !eligible(owner, ward) || WARDS.containsKey(ward.getUUID())) return EffectResult.refused();
		var armor = Artifacts.data(ctx.stack());
		if (armor == null || ctx.slot().equipmentSlot() != EquipmentSlot.CHEST) return EffectResult.refused();

		ServerLevel level = owner.level();
		Vow vow = new Vow(owner, ward, armor.instance(), level, level.getGameTime() + DURATION);
		OWNERS.put(owner.getUUID(), vow);
		WARDS.put(ward.getUUID(), vow);
		SignService.set(owner, POWER, DURATION, DURATION, Sign.NO_NUMBER);
		if (ward instanceof ServerPlayer player) SignService.set(player, MARK, DURATION, DURATION, Sign.NO_NUMBER);
		seal(vow);
		return EffectResult.success();
	}

	private static boolean eligible(ServerPlayer owner, LivingEntity ward) {
		if (ward instanceof ServerPlayer player) return Bulwark.allies(owner, player) && !CombatClock.inCombat(player);
		return ward instanceof TamableAnimal pet && pet.isTame() && pet.isOwnedBy(owner);
	}

	public static boolean eligibleSource(DamageSource source) {
		return DeathSaves.saveable(source) && !HitSources.byPlayerOrOwned(source)
			&& !source.is(DebtDamage.OATH) && !source.is(DamageTypes.STARVE);
	}

	private static boolean valid(Vow vow) {
		ServerPlayer owner = vow.owner();
		LivingEntity ward = vow.ward();
		if (!owner.isAlive() || owner.isRemoved() || owner.isSpectator() || owner.isCreative()
			|| owner.level() != vow.level() || ward.level() != vow.level() || ward.isRemoved()
			|| vow.level().getGameTime() >= vow.end()) return false;
		LoadoutEntry entry = LoadoutService.sounding(owner, POWER);
		return entry != null && entry.slot().equipmentSlot() == EquipmentSlot.CHEST && entry.instance().equals(vow.armor());
	}

	/** A valid vow reserves this rescue attempt even when the owner cannot afford its health cost. */
	public static boolean protecting(ServerPlayer ward) {
		Vow vow = WARDS.get(ward.getUUID());
		return vow != null && vow.ward() == ward && valid(vow)
			&& !CombatClock.inCombat(vow.owner()) && !CombatClock.inCombat(ward)
			&& Bulwark.friendly(vow.owner(), ward) && vow.owner().distanceToSqr(ward) <= RESCUE_REACH * RESCUE_REACH;
	}

	static boolean save(LivingEntity ward, DamageSource source, float amount) {
		Vow vow = WARDS.get(ward.getUUID());
		if (vow == null || ward != vow.ward() || !eligibleSource(source) || !valid(vow)) return false;
		ServerPlayer owner = vow.owner();
		// The pending death has already set the ward's health to zero. Only the PvP state, team and ownership
		// are relevant here; the full live-target admission gate was applied when the vow was placed.
		boolean protectedWard = ward instanceof ServerPlayer player
			? !CombatClock.inCombat(player) && Bulwark.friendly(owner, player)
			: eligible(owner, ward);
		if (!protectedWard || CombatClock.inCombat(owner) || owner.distanceToSqr(ward) > RESCUE_REACH * RESCUE_REACH
			|| !Float.isFinite(amount)) return false;
		var entry = LoadoutService.sounding(owner, POWER);
		float scale = entry == null ? 1F : entry.power().param("surety_health_cost_scale", 1F);
		float cost = Math.max(1, Math.clamp(amount * .5F, 1, 12) * scale);
		if (owner.getHealth() <= cost + 1) return false;

		end(vow);
		owner.setHealth(owner.getHealth() - cost);
		LodgeDebt.apply(owner, 8, LodgeDebt.RING_TICKS, false);
		ward.setHealth(Math.min(4, ward.getMaxHealth()));
		int grace = grace(ward, source);
		SignService.set(owner, SAVED, 60, 60, Sign.NO_NUMBER);
		if (ward instanceof ServerPlayer player) SignService.set(player, SAVED, grace, grace, Sign.NO_NUMBER);
		vow.level().playSound(null, ward.getX(), ward.getY(), ward.getZ(), VeldarSound.IRON_SURETY.event(), SoundSource.PLAYERS, .7F, 1.2F);
		seal(vow);
		return true;
	}

	public static int grace(LivingEntity ward, DamageSource source) {
		boolean fire = source.is(net.minecraft.tags.DamageTypeTags.IS_FIRE);
		if (fire) ward.clearFire();
		int duration = fire ? 60 : 20;
		if (ward.level() instanceof ServerLevel level) GRACE.put(ward.getUUID(), new Grace(ward, level.getGameTime() + duration));
		return duration;
	}

	private static boolean allowDamage(LivingEntity ward, DamageSource source, float amount) {
		Grace grace = GRACE.get(ward.getUUID());
		return grace == null || grace.ward() != ward || !(ward.level() instanceof ServerLevel level)
			|| level.getGameTime() >= grace.end() || !eligibleSource(source);
	}

	private static void tick(MinecraftServer server) {
		for (Vow vow : List.copyOf(OWNERS.values())) {
			if (!valid(vow) || !vow.ward().isAlive()
				|| (vow.ward() instanceof TamableAnimal pet && !eligible(vow.owner(), pet))) end(vow);
			else if (server.getTickCount() % 10 == 0) seal(vow);
		}
		GRACE.values().removeIf(grace -> !(grace.ward().level() instanceof ServerLevel level)
			|| !grace.ward().isAlive() || level.getGameTime() >= grace.end());
	}

	private static void chestChanged(LivingEntity entity, ItemStack current) {
		Vow vow = OWNERS.get(entity.getUUID());
		if (vow == null || vow.owner() != entity) return;
		var armor = Artifacts.data(current);
		if (armor == null || !vow.armor().equals(armor.instance())) end(vow);
	}

	private static void seal(Vow vow) {
		Vec3 at = vow.ward().getEyePosition().add(0, .35, 0);
		for (int i = 0; i < 6; i++) {
			double angle = i * Math.PI / 3;
			vow.level().sendParticles(SEAL, at.x + Math.cos(angle) * .43, at.y, at.z + Math.sin(angle) * .43, 1, 0, 0, 0, 0);
		}
	}

	private static void leaving(ServerPlayer player) {
		Vow own = OWNERS.get(player.getUUID());
		if (own != null) end(own);
		Vow held = WARDS.get(player.getUUID());
		if (held != null) end(held);
		GRACE.remove(player.getUUID());
	}

	private static void end(@Nullable Vow vow) {
		if (vow == null) return;
		OWNERS.remove(vow.owner().getUUID(), vow);
		WARDS.remove(vow.ward().getUUID(), vow);
		SignService.remove(vow.owner(), POWER);
		if (vow.ward() instanceof ServerPlayer player) SignService.remove(player, MARK);
	}
}
