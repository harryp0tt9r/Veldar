package dev.veldar.ritual;

import java.util.List;
import java.util.Set;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.resources.Identifier;

public record RitualStep(Identifier master, int step, boolean shardsEnabled,
		List<RitualShardCost> shards, RitualRequirement gift, RitualRequirement alloy, RitualRequirement memory, RitualRequirement hand) {
	public static final Set<String> FIELDS = Set.of("master", "step", "shards_enabled",
		"shards", "gift", "alloy", "memory", "hand");
	public static final Codec<RitualStep> CODEC = RecordCodecBuilder.create(i -> i.group(
		Identifier.CODEC.fieldOf("master").forGetter(RitualStep::master),
		Codec.intRange(2, 3).fieldOf("step").forGetter(RitualStep::step),
		Codec.BOOL.optionalFieldOf("shards_enabled", false).forGetter(RitualStep::shardsEnabled),
		RitualShardCost.CODEC.listOf(0, 3).optionalFieldOf("shards", List.of()).forGetter(RitualStep::shards),
		RitualRequirement.CODEC.fieldOf("gift").forGetter(RitualStep::gift),
		RitualRequirement.CODEC.fieldOf("alloy").forGetter(RitualStep::alloy),
		RitualRequirement.CODEC.fieldOf("memory").forGetter(RitualStep::memory),
		RitualRequirement.CODEC.fieldOf("hand").forGetter(RitualStep::hand)
	).apply(i, RitualStep::new));

	public RitualStep {
		shards = List.copyOf(shards);
	}

	public List<RitualRequirement> requirements() {
		return List.of(gift, alloy, memory, hand);
	}

	public int reserveGate() {
		return step == 3 ? 60 : 30;
	}

	public int etherCost() {
		return step == 3 ? 30 : 12;
	}
}
