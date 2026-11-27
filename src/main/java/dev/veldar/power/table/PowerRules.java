package dev.veldar.power.table;

import java.util.List;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.util.ExtraCodecs;

/**
 * The numbers every power shares (data/veldar/veldar/power_rules.json): the memory tier that shortens the cooldowns of
 * the events and by how much, the floor all reductions together stop at, the combat clock in ticks (read from 0.2.3),
 * and the Ether switches of 0.2.2: the line of the drop class as a share of the reserve (drip.line_share), how far
 * above the line a weakened passive wakes (drip.wake_share), whether the drop class charges at all (drip.enabled) and
 * the remainder rule (event_reserve). The mace ceiling of 0.2.4 (mace_player_cap, 10): the most damage one mace_smash hit
 * does to a player, whoever strikes (MaceCap). The limits of the short marks in server memory (0.2.8, TrailMemory,
 * docs/MASTER_POWERS.md «Следы в мире»): marks.per_player (64), marks.per_server (256) and marks.crowd (6: more players than
 * that near a mark thin its particles). The death obelisk's drain (0.2.7, docs/MASTER_POWERS.md «Обелиск тянет эфир»):
 * obelisk.drain_radius (6 blocks), obelisk.drain_share_by_power (the share of the reserve per second by the obelisk's power
 * band 100-67, 66-34, 33-1: 0.02, 0.01, 0.005) and obelisk.drain_period (20 ticks between passes). Every field is optional
 * and defaults to the shipped value, so a data pack may override one number.
 */
public record PowerRules(int memoryTier, double memoryFactor, double cooldownFloor, int combatTicks, double dripLineShare, double dripWakeShare,
		boolean dripEnabled, boolean eventReserve, float macePlayerCap, int marksPerPlayer, int marksPerServer, int marksCrowd,
		int obeliskDrainRadius, List<Double> obeliskDrainShares, int obeliskDrainPeriod, double chillScale,
		int secondWindThreshold, double secondWindMultiplier, double secondWindFillBelow) {
	public static final List<Double> DRAIN_SHARES = List.of(0.02, 0.01, 0.005);
	public static final PowerRules DEFAULT = new PowerRules(2, 0.75, 0.60, 200, 0.30, 0.10, true, true, 10.0F, 64, 256, 6, 6,
		DRAIN_SHARES, 20, 1.0, 60, 1.2, 0.90);

	public PowerRules {
		obeliskDrainShares = List.copyOf(obeliskDrainShares);
	}

	private static final Codec<PowerRules> BASE_CODEC = RecordCodecBuilder.create(i -> i.group(
		ExtraCodecs.POSITIVE_INT.optionalFieldOf("memory_tier", DEFAULT.memoryTier).forGetter(PowerRules::memoryTier),
		Codec.doubleRange(0.0, 1.0).optionalFieldOf("memory_factor", DEFAULT.memoryFactor).forGetter(PowerRules::memoryFactor),
		Codec.doubleRange(0.0, 1.0).optionalFieldOf("cooldown_floor", DEFAULT.cooldownFloor).forGetter(PowerRules::cooldownFloor),
		ExtraCodecs.POSITIVE_INT.optionalFieldOf("combat_ticks", DEFAULT.combatTicks).forGetter(PowerRules::combatTicks),
		Codec.doubleRange(0.0, 1.0).optionalFieldOf("drip.line_share", DEFAULT.dripLineShare).forGetter(PowerRules::dripLineShare),
		Codec.doubleRange(0.0, 1.0).optionalFieldOf("drip.wake_share", DEFAULT.dripWakeShare).forGetter(PowerRules::dripWakeShare),
		Codec.BOOL.optionalFieldOf("drip.enabled", DEFAULT.dripEnabled).forGetter(PowerRules::dripEnabled),
		Codec.BOOL.optionalFieldOf("event_reserve", DEFAULT.eventReserve).forGetter(PowerRules::eventReserve),
		ExtraCodecs.POSITIVE_FLOAT.optionalFieldOf("mace_player_cap", DEFAULT.macePlayerCap).forGetter(PowerRules::macePlayerCap),
		ExtraCodecs.POSITIVE_INT.optionalFieldOf("marks.per_player", DEFAULT.marksPerPlayer).forGetter(PowerRules::marksPerPlayer),
		ExtraCodecs.POSITIVE_INT.optionalFieldOf("marks.per_server", DEFAULT.marksPerServer).forGetter(PowerRules::marksPerServer),
		ExtraCodecs.NON_NEGATIVE_INT.optionalFieldOf("marks.crowd", DEFAULT.marksCrowd).forGetter(PowerRules::marksCrowd),
		ExtraCodecs.POSITIVE_INT.optionalFieldOf("obelisk.drain_radius", DEFAULT.obeliskDrainRadius).forGetter(PowerRules::obeliskDrainRadius),
		Codec.doubleRange(0.0, 1.0).listOf(3, 3).optionalFieldOf("obelisk.drain_share_by_power", DEFAULT.obeliskDrainShares)
			.forGetter(PowerRules::obeliskDrainShares),
		ExtraCodecs.POSITIVE_INT.optionalFieldOf("obelisk.drain_period", DEFAULT.obeliskDrainPeriod).forGetter(PowerRules::obeliskDrainPeriod)
	).apply(i, PowerRules::new));

	private record ColdRules(double scale, int threshold, double multiplier, double fillBelow) {
		private static final Codec<ColdRules> CODEC = RecordCodecBuilder.create(i -> i.group(
			Codec.doubleRange(0.0, 1.0).optionalFieldOf("chill.scale", DEFAULT.chillScale).forGetter(ColdRules::scale),
			ExtraCodecs.POSITIVE_INT.optionalFieldOf("second_wind.threshold", DEFAULT.secondWindThreshold).forGetter(ColdRules::threshold),
			Codec.doubleRange(1.0, 10.0).optionalFieldOf("second_wind.mult", DEFAULT.secondWindMultiplier).forGetter(ColdRules::multiplier),
			Codec.doubleRange(0.0, 1.0).optionalFieldOf("second_wind.fill_below", DEFAULT.secondWindFillBelow).forGetter(ColdRules::fillBelow)
		).apply(i, ColdRules::new));
	}

	public static final Codec<PowerRules> CODEC = Codec.pair(BASE_CODEC, ColdRules.CODEC).xmap(pair -> {
		PowerRules base = pair.getFirst();
		ColdRules cold = pair.getSecond();
		return new PowerRules(base.memoryTier, base.memoryFactor, base.cooldownFloor, base.combatTicks, base.dripLineShare, base.dripWakeShare,
			base.dripEnabled, base.eventReserve, base.macePlayerCap, base.marksPerPlayer, base.marksPerServer, base.marksCrowd,
			base.obeliskDrainRadius, base.obeliskDrainShares, base.obeliskDrainPeriod, cold.scale, cold.threshold, cold.multiplier, cold.fillBelow);
	}, rules -> com.mojang.datafixers.util.Pair.of(new PowerRules(rules.memoryTier, rules.memoryFactor, rules.cooldownFloor,
		rules.combatTicks, rules.dripLineShare, rules.dripWakeShare, rules.dripEnabled, rules.eventReserve, rules.macePlayerCap,
		rules.marksPerPlayer, rules.marksPerServer, rules.marksCrowd, rules.obeliskDrainRadius, rules.obeliskDrainShares,
		rules.obeliskDrainPeriod), new ColdRules(rules.chillScale, rules.secondWindThreshold, rules.secondWindMultiplier,
		rules.secondWindFillBelow)));

	// The 0.2.8 shape: cold and second wind at their shipped values
	public PowerRules(int memoryTier, double memoryFactor, double cooldownFloor, int combatTicks, double dripLineShare, double dripWakeShare,
			boolean dripEnabled, boolean eventReserve, float macePlayerCap, int marksPerPlayer, int marksPerServer, int marksCrowd,
			int obeliskDrainRadius, List<Double> obeliskDrainShares, int obeliskDrainPeriod) {
		this(memoryTier, memoryFactor, cooldownFloor, combatTicks, dripLineShare, dripWakeShare, dripEnabled, eventReserve, macePlayerCap, marksPerPlayer,
			marksPerServer, marksCrowd, obeliskDrainRadius, obeliskDrainShares, obeliskDrainPeriod, 1.0, 60, 1.2, 0.90);
	}

	public PowerRules(int memoryTier, double memoryFactor, double cooldownFloor, int combatTicks, double dripLineShare, double dripWakeShare,
			boolean dripEnabled, boolean eventReserve, float macePlayerCap, int marksPerPlayer, int marksPerServer, int marksCrowd) {
		this(memoryTier, memoryFactor, cooldownFloor, combatTicks, dripLineShare, dripWakeShare, dripEnabled, eventReserve, macePlayerCap, marksPerPlayer,
			marksPerServer, marksCrowd, 6, DRAIN_SHARES, 20);
	}

	// The 0.2.4 shape: the limits of the marks at their shipped values
	public PowerRules(int memoryTier, double memoryFactor, double cooldownFloor, int combatTicks, double dripLineShare, double dripWakeShare,
			boolean dripEnabled, boolean eventReserve, float macePlayerCap) {
		this(memoryTier, memoryFactor, cooldownFloor, combatTicks, dripLineShare, dripWakeShare, dripEnabled, eventReserve, macePlayerCap, 64, 256, 6);
	}

	// The 0.2.3 shape: the mace ceiling at its shipped value
	public PowerRules(int memoryTier, double memoryFactor, double cooldownFloor, int combatTicks, double dripLineShare, double dripWakeShare,
			boolean dripEnabled, boolean eventReserve) {
		this(memoryTier, memoryFactor, cooldownFloor, combatTicks, dripLineShare, dripWakeShare, dripEnabled, eventReserve, 10.0F, 64, 256, 6);
	}

	// The 0.2.1 shape: the Ether switches at their shipped values
	public PowerRules(int memoryTier, double memoryFactor, double cooldownFloor, int combatTicks) {
		this(memoryTier, memoryFactor, cooldownFloor, combatTicks, 0.30, 0.10, true, true, 10.0F, 64, 256, 6);
	}
}
