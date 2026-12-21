package dev.veldar.power;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.resources.Identifier;
import net.minecraft.util.ExtraCodecs;

/**
 * How one source grants a power: the key, the priority among grants on the same key (lower first), extra conditions,
 * the minimum stage of the source, the base cooldown for non-master sources in ticks (0 = none) and parameter overrides of the def. The slot
 * is not a field: it comes from the stack (PowerSlot.of). mana and manaClass are the Ether price and its cost class
 * (0.2.1: data only, charged from 0.2.2); no class means the free class 0. requiresTuning additionally limits the
 * grant to a genuine master with that tuning currently available (0.3.2).
 */
public record PowerGrant(Identifier power, GrantSource source, PowerKey key, int priority, List<PowerCondition> conditions,
		int minStage, int cooldownTicks, Map<String, Float> params, int mana, Optional<ManaClass> manaClass,
		Optional<Identifier> requiresTuning) {
	public static final Codec<PowerGrant> CODEC = RecordCodecBuilder.create(i -> i.group(
		Identifier.CODEC.fieldOf("power").forGetter(PowerGrant::power),
		GrantSource.CODEC.fieldOf("source").forGetter(PowerGrant::source),
		PowerKey.CODEC.optionalFieldOf("key", PowerKey.NONE).forGetter(PowerGrant::key),
		Codec.INT.optionalFieldOf("priority", 0).forGetter(PowerGrant::priority),
		PowerCondition.CODEC.listOf().optionalFieldOf("conditions", List.of()).forGetter(PowerGrant::conditions),
		ExtraCodecs.NON_NEGATIVE_INT.optionalFieldOf("min_stage", 0).forGetter(PowerGrant::minStage),
		ExtraCodecs.NON_NEGATIVE_INT.optionalFieldOf("cooldown", 0).forGetter(PowerGrant::cooldownTicks),
		Codec.unboundedMap(Codec.STRING, Codec.FLOAT).optionalFieldOf("params", Map.of()).forGetter(PowerGrant::params),
		ExtraCodecs.NON_NEGATIVE_INT.optionalFieldOf("mana", 0).forGetter(PowerGrant::mana),
		ManaClass.CODEC.optionalFieldOf("mana_class").forGetter(PowerGrant::manaClass),
		Identifier.CODEC.optionalFieldOf("requires_tuning").forGetter(PowerGrant::requiresTuning)
	).apply(i, PowerGrant::new));

	public PowerGrant {
		conditions = List.copyOf(conditions);
		params = Map.copyOf(params);
		// Accept the legacy field in old packs without reintroducing a recast lock.
		if (source == GrantSource.MASTER) cooldownTicks = 0;
	}

	// The pre-0.3.2 shape: no tuning requirement
	public PowerGrant(Identifier power, GrantSource source, PowerKey key, int priority, List<PowerCondition> conditions, int minStage,
			int cooldownTicks, Map<String, Float> params, int mana, Optional<ManaClass> manaClass) {
		this(power, source, key, priority, conditions, minStage, cooldownTicks, params, mana, manaClass, Optional.empty());
	}

	// A grant without a price: the 0.1 shape
	public PowerGrant(Identifier power, GrantSource source, PowerKey key, int priority, List<PowerCondition> conditions, int minStage,
			int cooldownTicks, Map<String, Float> params) {
		this(power, source, key, priority, conditions, minStage, cooldownTicks, params, 0, Optional.empty());
	}

	public boolean hasCooldown() {
		return cooldownTicks > 0;
	}

	/**
	 * Whether memory tier 2 shortens this grant's cooldown (power_rules.json memory_tier and memory_factor). A work
	 * power's cooldown is a lock against a double press and is never cut; a reaction, a road or a drip has no cooldown
	 * of its own to cut. The events are cut, and so is a free power with a pause of its own (the Набат: 20 minutes, tier
	 * 2: 15, docs/MASTER_POWERS.md).
	 */
	public boolean cutByMemoryTier() {
		return manaClass.isEmpty() || manaClass.get() == ManaClass.EVENT;
	}
}
