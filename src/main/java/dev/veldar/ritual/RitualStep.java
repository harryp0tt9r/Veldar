package dev.veldar.ritual;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;

public record RitualStep(Identifier master, int step, int reserveGate, int manaPercent, boolean shardsEnabled,
		List<RitualShardCost> shards, RitualRequirement gift, RitualRequirement alloy, RitualRequirement memory, RitualRequirement hand) {
	public static final Set<String> FIELDS = Set.of("master", "step", "reserve_gate", "mana_percent", "shards_enabled",
		"shards", "gift", "alloy", "memory", "hand");
	public static final Codec<RitualStep> CODEC = RecordCodecBuilder.create(i -> i.group(
		Identifier.CODEC.fieldOf("master").forGetter(RitualStep::master),
		Codec.INT.fieldOf("step").forGetter(RitualStep::step),
		Codec.INT.fieldOf("reserve_gate").forGetter(RitualStep::reserveGate),
		Codec.INT.fieldOf("mana_percent").forGetter(RitualStep::manaPercent),
		Codec.BOOL.fieldOf("shards_enabled").forGetter(RitualStep::shardsEnabled),
		RitualShardCost.CODEC.listOf(0, 2).optionalFieldOf("shards", List.of()).forGetter(RitualStep::shards),
		RitualRequirement.CODEC.fieldOf("gift").forGetter(RitualStep::gift),
		RitualRequirement.CODEC.fieldOf("alloy").forGetter(RitualStep::alloy),
		RitualRequirement.CODEC.fieldOf("memory").forGetter(RitualStep::memory),
		RitualRequirement.CODEC.fieldOf("hand").forGetter(RitualStep::hand)
	).apply(i, RitualStep::new));

	public RitualStep {
		shards = List.copyOf(shards);
	}

	public RitualRequirement requirement(Direction direction) {
		return switch (direction) {
			case NORTH -> gift;
			case EAST -> alloy;
			case SOUTH -> memory;
			case WEST -> hand;
			default -> throw new IllegalArgumentException("ritual pedestal direction must be horizontal: " + direction);
		};
	}

	public Map<Direction, RitualRequirement> requirements() {
		return Map.of(Direction.NORTH, gift, Direction.EAST, alloy, Direction.SOUTH, memory, Direction.WEST, hand);
	}

	public int manaCost(int reserve) {
		return Math.max(3, Math.ceilDiv(manaPercent * reserve, 100));
	}
}
