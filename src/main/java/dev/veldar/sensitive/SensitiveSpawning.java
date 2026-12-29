package dev.veldar.sensitive;

import java.util.ArrayList;
import java.util.List;

import dev.veldar.hearth.HearthService;
import dev.veldar.grave.ObeliskCorruption;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.ward.WardArea;
import dev.veldar.mana.ManaService;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Direction.Axis;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

public final class SensitiveSpawning {
	private static final int PERIOD = 200;
	private static final int TRIES = 4;
	private static final int LOCAL_RADIUS = 64;
	private static final int MIN_DISTANCE = 24;
	private static final int MAX_DISTANCE = 56;
	private static final String NATURAL_MARK = "veldar:natural_sensitive";

	private SensitiveSpawning() {}

	public static void register() {
		ServerTickEvents.END_LEVEL_TICK.register(SensitiveSpawning::tick);
		ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
			if (level.dimension().equals(ServerLevel.OVERWORLD) && entity instanceof SensitiveMob mob
				&& mob.entityTags().contains(NATURAL_MARK)) {
				SensitivePopulation.get(level).onLoad(mob, level.getGameTime());
			}
		});
		ServerEntityEvents.ENTITY_UNLOAD.register((entity, level) -> {
			if (level.dimension().equals(ServerLevel.OVERWORLD) && entity instanceof SensitiveMob mob
				&& mob.entityTags().contains(NATURAL_MARK)) {
				var reason = mob.getRemovalReason();
				boolean releases = SensitivePopulation.persists(mob) || (reason != null
					&& (reason.shouldDestroy() || !reason.shouldSave()));
				SensitivePopulation.get(level).unload(mob.getUUID(), level.getGameTime(), releases);
			}
		});
		ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
			if (entity instanceof SensitiveMob mob && mob.level() instanceof ServerLevel level
				&& level.dimension().equals(ServerLevel.OVERWORLD) && source.getEntity() instanceof ServerPlayer
				&& mob.entityTags().contains(NATURAL_MARK)) {
				SensitivePopulation.get(level).unload(mob.getUUID(), level.getGameTime(), true);
				SensitiveFatigue.get(level).record(mob.blockPosition(), level.getGameTime());
			}
		});
	}

	private static void tick(ServerLevel level) {
		if (!level.dimension().equals(ServerLevel.OVERWORLD)) return;
		long now = level.getGameTime();
		var slots = SensitivePopulation.get(level);
		slots.reconcile(now, now % PERIOD == 0);
		if (now % 6000 == 0) SensitiveFatigue.get(level).prune(now);
		if (now % PERIOD != 0 || !level.getGameRules().get(GameRules.SPAWN_MOBS)) return;
		var players = level.players().stream().filter(SensitiveSpawning::eligible).toList();
		if (players.isEmpty()) return;
		var population = new ArrayList<SensitiveMob>();
		level.getEntities(EntityTypeTest.forClass(SensitiveMob.class), mob -> mob.isAlive() && !mob.isRitualRisen(), population);
		for (SensitiveMob mob : population) {
			slots.releasePersistentSlot(mob, now);
		}
		for (ServerPlayer player : players) {
			if (!slots.hasRoom(now)) break;
			for (int attempt = 0; attempt < TRIES; attempt++) {
				BlockPos pos = sample(level, player);
				if (pos == null) continue;
				SensitiveMob spawned = tryAt(level, pos, player, players, population, level.getRandom().nextDouble(),
					level.getRandom().nextDouble());
				if (spawned == null) continue;
				population.add(spawned);
				break;
			}
		}
	}

	private static boolean eligible(ServerPlayer player) {
		GameType mode = player.gameMode();
		return player.isAlive() && !player.isSleeping() && (mode == GameType.SURVIVAL || mode == GameType.ADVENTURE);
	}

	private static BlockPos sample(ServerLevel level, ServerPlayer player) {
		BlockPos center = player.blockPosition();
		int x = center.getX() + level.getRandom().nextIntBetweenInclusive(-MAX_DISTANCE, MAX_DISTANCE);
		int z = center.getZ() + level.getRandom().nextIntBetweenInclusive(-MAX_DISTANCE, MAX_DISTANCE);
		var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
		if (chunk == null) return null;
		int surface = 1 + chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x & 15, z & 15);
		if (center.getY() >= surface - 6 && level.getRandom().nextInt(4) != 0) return new BlockPos(x, surface, z);
		int top = Math.min(surface - 1, center.getY() + level.getRandom().nextIntBetweenInclusive(-8, 12));
		for (int y = top; y > top - 12 && level.isInsideBuildHeight(y - 1); y--) {
			BlockPos pos = new BlockPos(x, y, z);
			if (chunk.getBlockState(pos).getCollisionShape(chunk, pos).isEmpty()
				&& chunk.getBlockState(pos.below()).isFaceSturdy(chunk, pos.below(), Direction.UP)) return pos;
		}
		return null;
	}

	static ServerPlayer ownerAt(Vec3 feet, List<ServerPlayer> players) {
		ServerPlayer nearest = null;
		double closest = Double.POSITIVE_INFINITY;
		for (ServerPlayer player : players) {
			double distance = player.distanceToSqr(feet);
			if (distance >= closest) continue;
			nearest = player;
			closest = distance;
		}
		return closest >= MIN_DISTANCE * MIN_DISTANCE && closest <= MAX_DISTANCE * MAX_DISTANCE ? nearest : null;
	}

	private static int localCap(ServerPlayer player) {
		int reserve = ManaService.maxCenti(player);
		if (reserve >= 9000) return 8;
		if (reserve >= 6000) return 6;
		if (reserve >= 3000) return 4;
		return 3;
	}

	static boolean hasRoom(Vec3 feet, List<ServerPlayer> players, List<SensitiveMob> population) {
		for (ServerPlayer player : players) {
			if (player.distanceToSqr(feet) > LOCAL_RADIUS * LOCAL_RADIUS) continue;
			int cap = localCap(player);
			for (SensitiveMob mob : population) {
				if (mob.distanceToSqr(player) <= LOCAL_RADIUS * LOCAL_RADIUS && --cap == 0) return false;
			}
		}
		return true;
	}

	static SensitiveMob tryAt(ServerLevel level, BlockPos pos, ServerPlayer candidateOwner, List<ServerPlayer> players,
								List<SensitiveMob> population, double roll, double kindRoll) {
		if (!level.getGameRules().get(GameRules.SPAWN_MOBS)
			|| !SensitivePopulation.get(level).hasRoom(level.getGameTime())) return null;
		var feet = Vec3.atBottomCenterOf(pos);
		if (ownerAt(feet, players) != candidateOwner || !hasRoom(feet, players, population)) return null;
		LevelChunk chunk = loaded(level, pos);
		if (chunk == null || !level.isInWorldBounds(pos.below()) || !level.isPositionEntityTicking(pos)) return null;
		BlockState floor = chunk.getBlockState(pos.below());
		if (!floor.isFaceSturdy(chunk, pos.below(), Direction.UP)) {
			if (!floor.is(SensitiveHabitat.ROADS)) return null;
			var shape = floor.getCollisionShape(chunk, pos.below());
			if (shape.isEmpty()) return null;
			feet = feet.add(0, shape.max(Axis.Y) - 1, 0);
		}
		double hearth = hearthFactor(level, pos);
		if (hearth == 0) return null;
		boolean cave = pos.getY() < chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, pos.getX() & 15, pos.getZ() & 15)
			&& level.getBrightness(LightLayer.SKY, pos) < 8;
		int obelisk = ObeliskCorruption.activePowerNear(level, Vec3.atCenterOf(pos), 48);
		var habitat = SensitiveHabitat.at(level, chunk, pos, cave, obelisk);
		double factor = hearth * SensitiveFatigue.get(level).multiplier(pos, level.getGameTime());
		if (!cave && !habitat.night()) factor *= 0.5;
		long moon = Math.floorMod(level.getOverworldClockTime() / 24_000, 8);
		if (moon == 0) factor *= 1.5;
		if (moon == 4) factor *= 0.75;
		double[] chances = new double[SensitiveKind.values().length];
		double total = 0;
		boolean hostileAllowed = level.getDifficulty() != Difficulty.PEACEFUL && level.isSpawningMonsters()
			&& level.getBrightness(LightLayer.BLOCK, pos) <= 7;
		hostileAllowed &= !WardArea.blocksNaturalSpawn(level, feet);
		for (SensitiveKind kind : SensitiveKind.values()) {
			if (kind.hostile() && !hostileAllowed) continue;
			double chance = habitat.baseChance(kind) * factor;
			chances[kind.ordinal()] = chance;
			total += chance;
		}
		if (roll >= spawnChance(total, obelisk)) return null;
		double choice = kindRoll * total;
		for (SensitiveKind kind : SensitiveKind.values()) {
			choice -= chances[kind.ordinal()];
			if (choice < 0) return spawn(level, feet, kind);
		}
		return null;
	}

	static double spawnChance(double chance, int obeliskPower) {
		if (obeliskPower <= 0) return Math.min(chance, 0.35);
		double bonus = obeliskPower >= 67 ? 2.0 : obeliskPower >= 34 ? 1.5 : 1.25;
		return Math.min(chance * bonus, 0.5);
	}

	private static SensitiveMob spawn(ServerLevel level, Vec3 feet, SensitiveKind kind) {
		var bounds = kind.type().getSpawnAABB(feet);
		if (bounds.maxY >= level.getMaxY() + 1 || !level.getWorldBorder().isWithinBounds(bounds)) return null;
		for (int x = (int)Math.floor(bounds.minX) >> 4; x <= (int)Math.floor(bounds.maxX) >> 4; x++) {
			for (int z = (int)Math.floor(bounds.minZ) >> 4; z <= (int)Math.floor(bounds.maxZ) >> 4; z++) {
				if (level.getChunkSource().getChunkNow(x, z) == null) return null;
			}
		}
		if (!level.noCollision(bounds) || level.containsAnyLiquid(bounds)) return null;
		var mob = kind.type().create(level, EntitySpawnReason.NATURAL);
		if (mob == null) return null;
		mob.snapTo(feet, level.getRandom().nextFloat() * 360, 0);
		if (!mob.checkSpawnObstruction(level)) return null;
		mob.finalizeSpawn(level, level.getCurrentDifficultyAt(BlockPos.containing(feet)), EntitySpawnReason.NATURAL, null);
		mob.addTag(NATURAL_MARK);
		return level.addFreshEntity(mob) ? mob : null;
	}

	static double hearthFactor(ServerLevel level, BlockPos pos) {
		var point = HearthService.point(level.getServer());
		if (point.isEmpty() || !point.get().dimension().equals(level.dimension())) return 1;
		BlockPos at = point.get().pos();
		if (!level.isInWorldBounds(at)) return 1;
		double distance = at.distSqr(pos);
		var chunk = loaded(level, at);
		// The saved binding protects its area until an already loaded chunk can confirm the block is gone.
		if (chunk != null && !chunk.getBlockState(at).is(VeldarBlocks.LAST_HEARTH)) return 1;
		if (distance <= 48 * 48) return 0;
		if (distance < 150 * 150) return 0.6;
		return distance > 400 * 400 ? 1.4 : 1;
	}

	private static LevelChunk loaded(ServerLevel level, BlockPos pos) {
		return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
	}
}
