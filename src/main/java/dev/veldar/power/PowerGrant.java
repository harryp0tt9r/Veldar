package dev.veldar.power;

import java.util.List;
import java.util.Map;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.resources.Identifier;
import net.minecraft.util.ExtraCodecs;

/**
 * How one source grants a power: the key, the priority among grants on the same key (lower first), extra conditions,
 * the minimum stage of the source, the base cooldown in ticks (0 = none) and parameter overrides of the def. The slot
 * is not a field: it comes from the stack (PowerSlot.of).
 */
public record PowerGrant(Identifier power, GrantSource source, PowerKey key, int priority, List<PowerCondition> conditions,
		int minStage, int cooldownTicks, Map<String, Float> params) {
	public static final Codec<PowerGrant> CODEC = RecordCodecBuilder.create(i -> i.group(
		Identifier.CODEC.fieldOf("power").forGetter(PowerGrant::power),
		GrantSource.CODEC.fieldOf("source").forGetter(PowerGrant::source),
		PowerKey.CODEC.optionalFieldOf("key", PowerKey.NONE).forGetter(PowerGrant::key),
		Codec.INT.optionalFieldOf("priority", 0).forGetter(PowerGrant::priority),
		PowerCondition.CODEC.listOf().optionalFieldOf("conditions", List.of()).forGetter(PowerGrant::conditions),
		ExtraCodecs.NON_NEGATIVE_INT.optionalFieldOf("min_stage", 0).forGetter(PowerGrant::minStage),
		ExtraCodecs.NON_NEGATIVE_INT.optionalFieldOf("cooldown", 0).forGetter(PowerGrant::cooldownTicks),
		Codec.unboundedMap(Codec.STRING, Codec.FLOAT).optionalFieldOf("params", Map.of()).forGetter(PowerGrant::params)
	).apply(i, PowerGrant::new));

	public PowerGrant {
		conditions = List.copyOf(conditions);
		params = Map.copyOf(params);
	}

	public boolean hasCooldown() {
		return cooldownTicks > 0;
	}
}
