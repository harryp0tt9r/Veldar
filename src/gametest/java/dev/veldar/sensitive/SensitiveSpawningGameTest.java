package dev.veldar.sensitive;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.mojang.serialization.JsonOps;

import dev.veldar.artifact.Grant;
import dev.veldar.data.HearthData;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.test.TestUtil;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

public final class SensitiveSpawningGameTest {
	@GameTest(padding = 32)
	public void facelessAndLostUseSharedCaps(GameTestHelper helper) {
		var level = helper.getLevel();
		var server = level.getServer();
		BlockPos pos = helper.absolutePos(new BlockPos(1, 1, 1)).above(8);
		var feet = Vec3.atBottomCenterOf(pos);
		var a = TestUtil.connect(level, feet.add(26, 0, 0), "SensitiveA");
		var b = TestUtil.connect(level, feet.add(29, 0, 0), "SensitiveB");
		a.player().setGameMode(GameType.SURVIVAL);
		b.player().setGameMode(GameType.SURVIVAL);
		var population = new ArrayList<SensitiveMob>();
		var players = List.of(b.player(), a.player());
		var difficulty = level.getDifficulty();
		var rules = level.getGameRules();
		boolean monsters = rules.get(GameRules.SPAWN_MONSTERS);
		boolean mobSpawning = rules.get(GameRules.SPAWN_MOBS);
		var hearthData = HearthData.get(server);
		var oldPoint = hearthData.point();
		var oldKeeper = hearthData.keeper();
		BlockPos hearth = pos.east(3);
		var oldHearth = level.getBlockState(hearth);
		var oldFloor = level.getBlockState(pos.below());
		try {
			server.setDifficulty(Difficulty.NORMAL, true);
			rules.set(GameRules.SPAWN_MONSTERS, true, server);
			rules.set(GameRules.SPAWN_MOBS, true, server);
			hearthData.clear();
			level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
			helper.assertTrue(SensitiveSpawning.ownerAt(feet, players) == a.player(),
				"only the nearest player owns overlapping candidates");
			helper.assertTrue(SensitiveSpawning.tryAt(level, pos, b.player(), players, population, 0, 0) == null,
				"the other player's attempt cannot spawn at the same point");
			helper.assertTrue(SensitiveSpawning.tryAt(level, pos, a.player(), players, population, 0.99, 0) == null,
				"a natural attempt must pass the chance roll");

			level.setBlockAndUpdate(hearth, VeldarBlocks.LAST_HEARTH.defaultBlockState());
			hearthData.set(GlobalPos.of(level.dimension(), hearth), Grant.of(a.player()));
			helper.assertTrue(SensitiveSpawning.tryAt(level, pos, a.player(), players, population, 0, 0) == null,
				"a lit Hearth rejects a successful roll");
			level.setBlockAndUpdate(hearth, Blocks.AIR.defaultBlockState());
			var faceless = SensitiveSpawning.tryAt(level, pos, a.player(), players, population, 0, 0);
			if (faceless != null) population.add(faceless);
			helper.assertTrue(faceless != null && faceless.kind() == SensitiveKind.FACELESS && level.getEntity(faceless.getUUID()) == faceless,
				"a successful natural attempt creates a separate Faceless");
			faceless.discard();

			server.setDifficulty(Difficulty.PEACEFUL, true);
			level.setBlockAndUpdate(pos.below(), Blocks.DIRT_PATH.defaultBlockState());
			var lost = SensitiveSpawning.tryAt(level, pos, a.player(), players, List.of(), 0, 0);
			if (lost != null) population.add(lost);
			helper.assertTrue(lost != null && lost.kind() == SensitiveKind.LOST && lost.getY() == pos.getY() - 1.0 / 16,
				"the neutral Lost appears on the road surface in Peaceful");
			lost.discard();
			rules.set(GameRules.SPAWN_MOBS, false, server);
			helper.assertTrue(SensitiveSpawning.tryAt(level, pos, a.player(), players, List.of(), 0, 0) == null,
				"disabling natural spawns also prevents neutral mobs from appearing");

			for (int i = 0; i < 3; i++) {
				var neighbor = SensitiveKind.LOST.type().create(level, EntitySpawnReason.COMMAND);
				neighbor.snapTo(feet.add(1 + i, 0, 0));
				population.add(neighbor);
			}
			var local = population.subList(population.size() - 3, population.size());
			helper.assertTrue(!SensitiveSpawning.hasRoom(feet, players, local),
				"overlapping players share the same three neighbors and limit");
		} finally {
			population.forEach(Entity::discard);
			level.setBlockAndUpdate(pos.below(), oldFloor);
			level.setBlockAndUpdate(hearth, oldHearth);
			hearthData.restore(oldPoint, oldKeeper);
			rules.set(GameRules.SPAWN_MONSTERS, monsters, server);
			rules.set(GameRules.SPAWN_MOBS, mobSpawning, server);
			server.setDifficulty(difficulty, true);
			b.leave();
			a.leave();
		}
		helper.succeed();
	}

	@GameTest
	public void worldSlotsSurviveUnloadAndRestart(GameTestHelper helper) {
		var data = new SensitivePopulation();
		long now = 100_000;
		UUID returning = UUID.randomUUID();
		helper.assertTrue(data.admit(returning, now), "the first spawn claims a slot");
		for (int i = 1; i < SensitivePopulation.CAP; i++) {
			helper.assertTrue(data.admit(UUID.randomUUID(), now), "fill all 32 slots");
		}
		data.unload(returning, now + 1, false);
		var encoded = SensitivePopulation.CODEC.encodeStart(JsonOps.INSTANCE, data).getOrThrow();
		var restarted = SensitivePopulation.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow();
		helper.assertTrue(!restarted.admit(UUID.randomUUID(), now + 2), "unloading or restarting does not free a fresh reservation");
		helper.assertTrue(restarted.admit(returning, now + 2), "the same individual returns without claiming a second slot");
		restarted.unload(returning, now + 3, true);
		helper.assertTrue(restarted.admit(UUID.randomUUID(), now + 3), "destruction immediately frees a slot");
		helper.assertTrue(restarted.hasRoom(now + SensitivePopulation.RESERVATION + 1), "expired unloaded individuals cannot block new spawns");
		helper.succeed();
	}

	@GameTest
	public void boatPassengerKeepsWorldSlotAfterDismount(GameTestHelper helper) {
		// The GameTest builder otherwise marks the mob permanent before it ever enters the boat.
		var mob = helper.spawnEntity(SensitiveKind.LOST.type(), new Vec3(1.5, 1, 1.5))
			.requirePersistence(false).spawn();
		var boat = helper.spawn(EntityTypes.OAK_BOAT, new Vec3(2.5, 1, 1.5));
		var slots = new SensitivePopulation();
		long now = helper.getLevel().getGameTime();
		try {
			helper.assertTrue(!SensitivePopulation.persists(mob), "ordinary natural mob starts without persistence");
			slots.onLoad(mob, now);
			for (int i = 1; i < SensitivePopulation.CAP; i++) slots.admit(UUID.randomUUID(), now);
			helper.assertTrue(mob.startRiding(boat, true, false), "the Lost boards the boat");
			helper.assertTrue(mob.requiresCustomPersistence(), "the vehicle grants temporary vanilla persistence");
			slots.releasePersistentSlot(mob, now + 1);
			helper.assertTrue(!slots.hasRoom(now + 1), "a passenger still occupies its original slot");
			mob.stopRiding();
			slots.releasePersistentSlot(mob, now + 2);
			helper.assertTrue(!slots.hasRoom(now + 2), "dismounting leaves the same full population");
			mob.setPersistenceRequired();
			slots.releasePersistentSlot(mob, now + 3);
			helper.assertTrue(slots.hasRoom(now + 3), "a permanently persistent mob can still release its slot");
		} finally {
			mob.discard();
			boat.discard();
		}
		helper.succeed();
	}

	@GameTest
	public void fatigueRoundTripsAndDecays(GameTestHelper helper) {
		BlockPos at = new BlockPos(-1, 70, -64);
		long start = 100_000;
		var data = new SensitiveFatigue(List.of());
		for (int i = 0; i < 8; i++) data.record(at, start);
		var json = SensitiveFatigue.CODEC.encodeStart(JsonOps.INSTANCE, data).getOrThrow();
		var reloaded = SensitiveFatigue.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
		helper.assertTrue(reloaded.multiplier(at, start) == 0.5, "eight kills halve the saved chance");
		helper.assertTrue(reloaded.multiplier(at.east(), start) == 1, "a neighboring 64x64 cell is fresh");
		helper.assertTrue(reloaded.multiplier(at.above(120), start) == 0.5, "altitude does not reset the same site");
		helper.assertTrue(reloaded.multiplier(at, start + 3600) == Math.pow(0.5, 7.0 / 8), "one kill fades every three minutes");
		helper.assertTrue(reloaded.multiplier(at, start + 72_000) == 1, "the site recovers within an hour");
		helper.assertTrue(SensitiveSpawning.spawnChance(0.34, 100) == 0.5, "the maximum Obelisk bonus keeps its probability ceiling");
		helper.succeed();
	}

	@GameTest
	public void speciesUseSeparateHabitatRules(GameTestHelper helper) {
		var ordinary = new SensitiveHabitat(false, false, false, false, false, false, false, 0);
		var ruins = new SensitiveHabitat(true, true, true, true, false, false, false, 0);
		var cave = new SensitiveHabitat(false, false, false, false, false, true, false, 0);
		var atNight = new SensitiveHabitat(false, false, false, false, false, false, true, 0);
		var rooted = new SensitiveHabitat(false, false, false, false, false, false, false, 42);
		helper.assertTrue(ordinary.baseChance(SensitiveKind.FACELESS) > 0
			&& ruins.baseChance(SensitiveKind.FACELESS) > ordinary.baseChance(SensitiveKind.FACELESS), "Faceless favor settlement ruins");
		helper.assertTrue(ruins.baseChance(SensitiveKind.WATCHMAN) > 0 && ordinary.baseChance(SensitiveKind.WATCHMAN) == 0,
			"Watchmen require military ruins");
		helper.assertTrue(cave.baseChance(SensitiveKind.CRAWLER) > atNight.baseChance(SensitiveKind.CRAWLER)
			&& atNight.baseChance(SensitiveKind.CRAWLER) > 0 && rooted.baseChance(SensitiveKind.CRAWLER) > 0, "Crawlers can use three habitats");
		helper.assertTrue(ruins.baseChance(SensitiveKind.FOLDER) > 0 && rooted.baseChance(SensitiveKind.FOLDER) > 0
			&& ordinary.baseChance(SensitiveKind.FOLDER) == 0, "Folders require magic ruins or an active root");
		helper.assertTrue(ordinary.baseChance(SensitiveKind.LOST) == 0 && ruins.baseChance(SensitiveKind.LOST) > 0,
			"Lost can spawn in abandoned homes");
		helper.succeed();
	}
}
