package dev.veldar.power.table;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.util.ExtraCodecs;

/**
 * The numbers every power shares (data/veldar/veldar/power_rules.json): the memory tier that shortens the cooldowns of
 * the events and by how much, the floor all reductions together stop at, and the combat clock in ticks (read from
 * 0.2.3). Every field is optional and defaults to the shipped value, so a data pack may override one number.
 */
public record PowerRules(int memoryTier, double memoryFactor, double cooldownFloor, int combatTicks) {
	public static final PowerRules DEFAULT = new PowerRules(2, 0.75, 0.60, 200);

	public static final Codec<PowerRules> CODEC = RecordCodecBuilder.create(i -> i.group(
		ExtraCodecs.POSITIVE_INT.optionalFieldOf("memory_tier", DEFAULT.memoryTier).forGetter(PowerRules::memoryTier),
		Codec.doubleRange(0.0, 1.0).optionalFieldOf("memory_factor", DEFAULT.memoryFactor).forGetter(PowerRules::memoryFactor),
		Codec.doubleRange(0.0, 1.0).optionalFieldOf("cooldown_floor", DEFAULT.cooldownFloor).forGetter(PowerRules::cooldownFloor),
		ExtraCodecs.POSITIVE_INT.optionalFieldOf("combat_ticks", DEFAULT.combatTicks).forGetter(PowerRules::combatTicks)
	).apply(i, PowerRules::new));
}
