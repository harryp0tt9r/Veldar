package dev.veldar.crucible;

import java.util.Map;

import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;

import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;

public final class CrucibleVisuals {
	private static final int FALLBACK_COLOUR = 0xB9C7D6;
	private static final Map<Identifier, Integer> MASTER_COLOURS = Map.ofEntries(
		Map.entry(Identifier.fromNamespaceAndPath("veldar", "iron_heart"), 0xD9826B),
		Map.entry(Identifier.fromNamespaceAndPath("veldar", "night_hag"), 0xA889D8),
		Map.entry(Identifier.fromNamespaceAndPath("veldar", "storm_petrel"), 0x76BDE8),
		Map.entry(Identifier.fromNamespaceAndPath("veldar", "starfall"), 0xF2D57E),
		Map.entry(Identifier.fromNamespaceAndPath("veldar", "dry_wind"), 0xD9B36C),
		Map.entry(Identifier.fromNamespaceAndPath("veldar", "snake_tongue"), 0x79C98B),
		Map.entry(Identifier.fromNamespaceAndPath("veldar", "great_serpent"), 0x69BFA8),
		Map.entry(Identifier.fromNamespaceAndPath("veldar", "windfall"), 0x9CCB72),
		Map.entry(Identifier.fromNamespaceAndPath("veldar", "earth_rumble"), 0xB58A62),
		Map.entry(Identifier.fromNamespaceAndPath("veldar", "lodestar"), 0xB69BE8)
	);

	private CrucibleVisuals() {
	}

	public static int sendOfferingBeams(CrucibleBlockEntity crucible, ServerLevel level) {
		int beams = 0;
		DustParticleOptions dust = new DustParticleOptions(masterColour(crucible), 0.45F);
		for (CrucibleBlockEntity.PedestalAt at : crucible.pedestals(level)) {
			if (at.pedestal().getItem().isEmpty()) continue;
			double dx = at.direction().getStepX();
			double dz = at.direction().getStepZ();
			double centreX = crucible.getBlockPos().getX() + 0.5;
			double centreZ = crucible.getBlockPos().getZ() + 0.5;
			double startX = at.pos().getX() + 0.5 + dx * 0.28;
			double startZ = at.pos().getZ() + 0.5 + dz * 0.28;
			double endX = centreX + dx * 0.68;
			double endZ = centreZ + dz * 0.68;
			for (int step = 0; step < 5; step++) {
				double t = step / 4.0;
				double y = crucible.getBlockPos().getY() + 1.65 + Math.sin(t * Math.PI) * 0.18;
				level.sendParticles(dust, startX + (endX - startX) * t, y, startZ + (endZ - startZ) * t,
					1, 0, 0, 0, 0);
			}
			beams++;
		}
		return beams;
	}

	private static int masterColour(CrucibleBlockEntity crucible) {
		ArtifactData data = Artifacts.data(crucible.getItem());
		if (data == null || data.master().isEmpty()) return FALLBACK_COLOUR;
		return MASTER_COLOURS.getOrDefault(data.master().get(), FALLBACK_COLOUR);
	}
}
