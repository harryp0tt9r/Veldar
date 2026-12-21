package dev.veldar.drought;

import java.util.LinkedHashMap;
import java.util.Map;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;

import io.netty.buffer.ByteBuf;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;

import dev.veldar.fx.VeldarSound;
import dev.veldar.fx.Mote;
import dev.veldar.Veldar;
import dev.veldar.combat.CanAffect;
import dev.veldar.combat.HitSources;
import dev.veldar.combat.DamageHooks;
import dev.veldar.item.VeldarComponents;
import dev.veldar.power.EffectResult;
import dev.veldar.power.LoadoutEntry;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerEffect;
import dev.veldar.power.PowerEffects;
import dev.veldar.power.PowerSlot;
import dev.veldar.sensitive.SensitiveMob;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignService;

public final class Census implements PowerEffect {
	public static final Identifier POWER = Veldar.id("census");
	private static final Identifier APPLIED = POWER.withSuffix("_applied");
	private static final int SPECIES_LIMIT = 48;
	private static final int KILL_LIMIT = 9999;
	private static final int TARGET_LIMIT = 8;
	private static final Mote ASH = Mote.Shape.ASH.of(Drought.ASH, 1.4F);
	public static final Codec<Map<Identifier, Integer>> CODEC = Codec.unboundedMap(Identifier.CODEC, Codec.intRange(1, KILL_LIMIT))
		.validate(map -> map.size() <= SPECIES_LIMIT ? DataResult.success(Map.copyOf(map)) : DataResult.error(() -> "Too many census entries"));
	public static final StreamCodec<ByteBuf, Map<Identifier, Integer>> STREAM_CODEC = ByteBufCodecs.fromCodec(CODEC);

	private Census() {
	}

	public static void init() {
		PowerEffects.register(POWER, new Census());
		ServerLivingEntityEvents.AFTER_DEATH.register(Census::killed);
		DamageHooks.register(DamageHooks.Stage.AFTER_ARMOR, DamageHooks.ORDER_BONUS, "census", Census::damageBonus);
	}

	public static Map<Identifier, Integer> counts(ItemStack sword) {
		return sword.getOrDefault(VeldarComponents.CENSUS, Map.of());
	}

	private static void killed(LivingEntity victim, DamageSource source) {
		if (!(victim instanceof Mob mob) || !(source.getEntity() instanceof ServerPlayer player) || !HitSources.directMelee(source, player)
			|| (mob instanceof SensitiveMob sensitive && (sensitive.isLostDefender() || sensitive.isRitualRisen()))
			|| !sounding(player, Drought.POWER)) return;
		ItemStack sword = player.getMainHandItem();
		Identifier species = BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType());
		Map<Identifier, Integer> counts = counts(sword);
		int before = counts.getOrDefault(species, 0);
		if (before >= KILL_LIMIT || before == 0 && counts.size() >= SPECIES_LIMIT) return;
		Map<Identifier, Integer> updated = new LinkedHashMap<>(counts);
		updated.put(species, before + 1);
		sword.set(VeldarComponents.CENSUS, Map.copyOf(updated));
	}

	private static float damageBonus(LivingEntity victim, DamageSource source, float damage) {
		if (!(victim instanceof Mob mob) || !(source.getEntity() instanceof ServerPlayer player) || !HitSources.directMelee(source, player)
			|| !sounding(player, POWER)) return damage;
		int kills = counts(player.getMainHandItem()).getOrDefault(BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType()), 0);
		return damage * (1 + Math.min(10, kills / 50) / 100F);
	}

	private static boolean sounding(ServerPlayer player, Identifier power) {
		LoadoutEntry entry = LoadoutService.sounding(player, power);
		return entry != null && entry.slot() == PowerSlot.MAINHAND;
	}

	@Override
	public boolean showsPressSign() {
		return true;
	}

	@Override
	public EffectResult apply(PowerContext ctx) {
		ServerPlayer player = ctx.player();
		Mob target = Thirst.target(player, 24);
		if (target == null) return EffectResult.refused();
		Identifier species = BuiltInRegistries.ENTITY_TYPE.getKey(target.getType());
		int stacks = 2 + Math.min(2, counts(ctx.stack()).getOrDefault(species, 0) / 100);
		float radius = ctx.power().param("census_radius", 12F);
		var level = player.level();
		int affected = Drought.layAtLeast(target, stacks) ? 1 : 0;
		for (Mob mob : Drought.ashTargets(level, target, radius, candidate ->
			candidate.getType().equals(target.getType()) && CanAffect.enemy(candidate))) {
			if (affected >= TARGET_LIMIT) break;
			if (Drought.layAtLeast(mob, stacks)) affected++;
		}
		if (affected == 0) return EffectResult.refused();
		Vec3 at = target.getBoundingBox().getCenter();
		level.sendParticles(ASH, at.x, at.y, at.z, 28, .4, .5, .4, .01);
		level.playSound(null, at.x, at.y, at.z, VeldarSound.DROUGHT_CENSUS.event(), SoundSource.PLAYERS, .85F, .7F);
		SignService.set(player, APPLIED, 80, 80, affected);
		return EffectResult.success();
	}
}
