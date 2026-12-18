package dev.veldar.sensitive;

import dev.veldar.Veldar;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.Structure;

record SensitiveHabitat(boolean settlementRuin, boolean militaryRuin, boolean magicalRuin, boolean abandonedHome,
						boolean road, boolean cave, boolean night, boolean openSky, int obeliskPower) {
	private static final TagKey<Structure> SETTLEMENT_RUINS = structureTag("settlement_ruins");
	private static final TagKey<Structure> MILITARY_RUINS = structureTag("military_ruins");
	private static final TagKey<Structure> MAGICAL_RUINS = structureTag("magical_ruins");
	private static final TagKey<Structure> ABANDONED_HOMES = structureTag("abandoned_homes");
	static final TagKey<Block> ROADS = TagKey.create(Registries.BLOCK, Veldar.id("sensitive/roads"));

	private static TagKey<Structure> structureTag(String name) {
		return TagKey.create(Registries.STRUCTURE, Veldar.id("sensitive/" + name));
	}

	static SensitiveHabitat at(ServerLevel level, LevelChunk chunk, BlockPos pos, boolean cave, int obeliskPower) {
		var registry = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
		boolean settlement = false;
		boolean military = false;
		boolean magical = false;
		boolean home = false;
		for (var entry : chunk.getAllReferences().entrySet()) {
			var structure = entry.getKey();
			var holder = registry.wrapAsHolder(structure);
			boolean isSettlement = holder.is(SETTLEMENT_RUINS);
			boolean isMilitary = holder.is(MILITARY_RUINS);
			boolean isMagical = holder.is(MAGICAL_RUINS);
			boolean isHome = holder.is(ABANDONED_HOMES);
			if (!isSettlement && !isMilitary && !isMagical && !isHome) continue;
			for (long reference : entry.getValue()) {
				// The start can be in a different chunk even when the candidate's chunk is ticking.
				var startChunk = level.getChunkSource().getChunkNow(ChunkPos.getX(reference), ChunkPos.getZ(reference));
				if (startChunk == null) continue;
				var start = startChunk.getStartForStructure(structure);
				if (start == null || !start.isValid() || start.getPieces().stream()
					.noneMatch(piece -> piece.getBoundingBox().isInside(pos.below()))) continue;
				settlement |= isSettlement;
				military |= isMilitary;
				magical |= isMagical;
				home |= isHome;
				break;
			}
		}
		return new SensitiveHabitat(settlement, military, magical, home, chunk.getBlockState(pos.below()).is(ROADS),
			cave, level.isDarkOutside(), level.canSeeSky(pos), obeliskPower);
	}

	double baseChance(SensitiveKind kind) {
		return switch (kind) {
			case FACELESS -> settlementRuin ? 0.24 : 0.012;
			case WATCHMAN -> militaryRuin ? 0.18 : 0;
			case CRAWLER -> cave ? 0.14 : ((night && openSky) || obeliskPower > 0 ? 0.05 : 0);
			case FOLDER -> magicalRuin || obeliskPower > 0 ? 0.12 : 0;
			case LOST -> road || abandonedHome ? 0.12 : 0;
		};
	}
}
