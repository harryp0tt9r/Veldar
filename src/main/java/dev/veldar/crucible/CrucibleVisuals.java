package dev.veldar.crucible;

import java.util.List;
import java.util.Map;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;

import dev.veldar.fx.Mote;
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
		BlockPos centre = crucible.getBlockPos();
		Mote dust = Mote.Shape.FACET.of(masterColour(crucible), 0.45F);
		ArtifactData data = Artifacts.data(crucible.getItem());
		List<PedestalBlockEntity> pedestals = data != null && data.master().isPresent() && data.stage() <= 2
			? CrucibleStructure.findPedestals(level, centre, CrucibleLayout.LARGE)
			: List.of();
		if (pedestals.isEmpty()) pedestals = crucible.pedestals(level).stream().map(CrucibleBlockEntity.PedestalAt::pedestal).toList();
		int beams = 0;
		for (var pedestal : pedestals) {
			if (pedestal.getItem().isEmpty()) continue;
			BlockPos pos = pedestal.getBlockPos();
			double distance = Math.sqrt(centre.distSqr(pos));
			double dx = (pos.getX() - centre.getX()) / distance;
			double dz = (pos.getZ() - centre.getZ()) / distance;
			double startX = pos.getX() + 0.5 + dx * 0.28;
			double startZ = pos.getZ() + 0.5 + dz * 0.28;
			double endX = centre.getX() + 0.5 + dx * 0.68;
			double endZ = centre.getZ() + 0.5 + dz * 0.68;
			for (int step = 0; step < 5; step++) {
				double t = step / 4.0;
				double y = centre.getY() + 1.65 + Math.sin(t * Math.PI) * 0.18;
				level.sendParticles(dust, startX + (endX - startX) * t, y, startZ + (endZ - startZ) * t,
					1, 0, 0, 0, 0);
			}
			beams++;
		}
		return beams;
	}

	public static void sendRitePull(CrucibleBlockEntity crucible, ServerLevel level, net.minecraft.core.BlockPos pedestal,
			int tick) {
		Mote dust = Mote.Shape.FACET.of(masterColour(crucible), 0.4F);
		double progress = (tick % 5) / 4.0;
		double x = pedestal.getX() + 0.5 + (crucible.getBlockPos().getX() - pedestal.getX()) * progress;
		double z = pedestal.getZ() + 0.5 + (crucible.getBlockPos().getZ() - pedestal.getZ()) * progress;
		double y = crucible.getBlockPos().getY() + 1.65 + Math.sin(progress * Math.PI) * 0.18;
		level.sendParticles(dust, x, y, z, 1, 0, 0, 0, 0);
	}

	public static void sendRiteEther(CrucibleBlockEntity crucible, ServerLevel level,
			net.minecraft.server.level.ServerPlayer owner, int tick) {
		Mote dust = Mote.Shape.FACET.of(masterColour(crucible), 0.35F);
		double progress = (tick % 10) / 9.0;
		double x = owner.getX() + (crucible.getBlockPos().getX() + 0.5 - owner.getX()) * progress;
		double y = owner.getEyeY() + (crucible.getBlockPos().getY() + 1.5 - owner.getEyeY()) * progress;
		double z = owner.getZ() + (crucible.getBlockPos().getZ() + 0.5 - owner.getZ()) * progress;
		level.sendParticles(dust, x, y, z, 1, 0, 0, 0, 0);
	}

	public static void sendRiteRise(CrucibleBlockEntity crucible, ServerLevel level, int tick) {
		crucible.setRiteRise(tick);
		Mote dust = Mote.Shape.FACET.of(masterColour(crucible), 0.4F);
		double angle = tick * Math.PI / 10.0;
		level.sendParticles(dust, crucible.getBlockPos().getX() + 0.5 + Math.cos(angle) * 0.45,
			crucible.getBlockPos().getY() + 1.4 + tick / 80.0,
			crucible.getBlockPos().getZ() + 0.5 + Math.sin(angle) * 0.45, 1, 0, 0, 0, 0);
	}

	private static int masterColour(CrucibleBlockEntity crucible) {
		ArtifactData data = Artifacts.data(crucible.getItem());
		if (data == null || data.master().isEmpty()) return FALLBACK_COLOUR;
		return MASTER_COLOURS.getOrDefault(data.master().get(), FALLBACK_COLOUR);
	}
}
