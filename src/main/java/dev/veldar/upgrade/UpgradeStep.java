package dev.veldar.upgrade;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.resources.Identifier;

import dev.veldar.artifact.ArtifactData;
import dev.veldar.power.PowerGrant;

/** One complete upgrade file: exactly one of stage and tuning identifies the step. */
public record UpgradeStep(Identifier master, Optional<Integer> stage, Optional<Identifier> tuning, int requiredStage,
		List<PowerGrant> adds, Map<String, Float> params, List<Identifier> incompatibleWith) {
	public static final Codec<UpgradeStep> CODEC = RecordCodecBuilder.create(i -> i.group(
		Identifier.CODEC.fieldOf("master").forGetter(UpgradeStep::master),
		Codec.intRange(0, ArtifactData.MAX_STAGE).optionalFieldOf("stage").forGetter(UpgradeStep::stage),
		Identifier.CODEC.optionalFieldOf("tuning").forGetter(UpgradeStep::tuning),
		Codec.intRange(0, ArtifactData.MAX_STAGE).optionalFieldOf("required_stage", 0).forGetter(UpgradeStep::requiredStage),
		PowerGrant.CODEC.listOf().optionalFieldOf("adds", List.of()).forGetter(UpgradeStep::adds),
		Codec.unboundedMap(Codec.STRING, Codec.FLOAT).optionalFieldOf("params", Map.of()).forGetter(UpgradeStep::params),
		Identifier.CODEC.listOf().optionalFieldOf("incompatible_with", List.of()).forGetter(UpgradeStep::incompatibleWith)
	).apply(i, UpgradeStep::new));

	public UpgradeStep {
		adds = List.copyOf(adds);
		params = Map.copyOf(params);
		incompatibleWith = List.copyOf(incompatibleWith);
	}

	public UpgradeStep(Identifier master, Optional<Integer> stage, Optional<Identifier> tuning, int requiredStage,
			List<PowerGrant> adds, Map<String, Float> params) {
		this(master, stage, tuning, requiredStage, adds, params, List.of());
	}

	public boolean validShape() {
		return stage.isPresent() != tuning.isPresent() && (tuning.isEmpty() || stage.isEmpty());
	}
}
