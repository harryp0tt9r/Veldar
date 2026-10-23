package dev.veldar.power.table;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.util.ExtraCodecs;

/**
 * The numbers every power shares (data/veldar/veldar/power_rules.json): the memory tier that shortens the cooldowns of
 * the events and by how much, the floor all reductions together stop at, the combat clock in ticks (read from 0.2.3),
 * and the Ether switches of 0.2.2: the line of the drop class as a share of the reserve (drip.line_share), how far
 * above the line a weakened passive wakes (drip.wake_share), whether the drop class charges at all (drip.enabled) and
 * the remainder rule (event_reserve). The mace ceiling of 0.2.4 (mace_player_cap, 10): the most damage one mace_smash hit
 * does to a player, whoever strikes (MaceCap). Every field is optional and defaults to the shipped value, so a data pack
 * may override one number.
 */
public record PowerRules(int memoryTier, double memoryFactor, double cooldownFloor, int combatTicks, double dripLineShare, double dripWakeShare,
		boolean dripEnabled, boolean eventReserve, float macePlayerCap) {
	public static final PowerRules DEFAULT = new PowerRules(2, 0.75, 0.60, 200, 0.30, 0.10, true, true, 10.0F);

	public static final Codec<PowerRules> CODEC = RecordCodecBuilder.create(i -> i.group(
		ExtraCodecs.POSITIVE_INT.optionalFieldOf("memory_tier", DEFAULT.memoryTier).forGetter(PowerRules::memoryTier),
		Codec.doubleRange(0.0, 1.0).optionalFieldOf("memory_factor", DEFAULT.memoryFactor).forGetter(PowerRules::memoryFactor),
		Codec.doubleRange(0.0, 1.0).optionalFieldOf("cooldown_floor", DEFAULT.cooldownFloor).forGetter(PowerRules::cooldownFloor),
		ExtraCodecs.POSITIVE_INT.optionalFieldOf("combat_ticks", DEFAULT.combatTicks).forGetter(PowerRules::combatTicks),
		Codec.doubleRange(0.0, 1.0).optionalFieldOf("drip.line_share", DEFAULT.dripLineShare).forGetter(PowerRules::dripLineShare),
		Codec.doubleRange(0.0, 1.0).optionalFieldOf("drip.wake_share", DEFAULT.dripWakeShare).forGetter(PowerRules::dripWakeShare),
		Codec.BOOL.optionalFieldOf("drip.enabled", DEFAULT.dripEnabled).forGetter(PowerRules::dripEnabled),
		Codec.BOOL.optionalFieldOf("event_reserve", DEFAULT.eventReserve).forGetter(PowerRules::eventReserve),
		ExtraCodecs.POSITIVE_FLOAT.optionalFieldOf("mace_player_cap", DEFAULT.macePlayerCap).forGetter(PowerRules::macePlayerCap)
	).apply(i, PowerRules::new));

	// The 0.2.3 shape: the mace ceiling at its shipped value
	public PowerRules(int memoryTier, double memoryFactor, double cooldownFloor, int combatTicks, double dripLineShare, double dripWakeShare,
			boolean dripEnabled, boolean eventReserve) {
		this(memoryTier, memoryFactor, cooldownFloor, combatTicks, dripLineShare, dripWakeShare, dripEnabled, eventReserve, 10.0F);
	}

	// The 0.2.1 shape: the Ether switches at their shipped values
	public PowerRules(int memoryTier, double memoryFactor, double cooldownFloor, int combatTicks) {
		this(memoryTier, memoryFactor, cooldownFloor, combatTicks, 0.30, 0.10, true, true, 10.0F);
	}
}
