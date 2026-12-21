package dev.veldar.starfall;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;

import net.minecraft.commands.arguments.EntityAnchorArgument.Anchor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.combat.CombatClock;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.master.MasterService;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.reserve.ReserveSources;
import dev.veldar.power.DispatchReport;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerKey;
import dev.veldar.power.Powers;
import dev.veldar.test.ManaTestUtil;
import dev.veldar.test.TestUtil;

public final class StarRoadChunkGameTest {
	@GameTest
	public void pinnedStarsReplaceOldestExpireAndCostNothingToRemove(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			TestUtil.Connected connection = TestUtil.connect(helper);
			ServerPlayer player = connection.player();
			var owner = player.getUUID();
			StarRoadData data = StarRoadData.get(helper.getLevel().getServer());
			try {
				player.setGameMode(GameType.SURVIVAL);
				ItemStack boots = TestUtil.master(helper, "starfall", player.nameAndId(), 3);
				player.setItemSlot(EquipmentSlot.FEET, boots);
				Vec3 feet = helper.absoluteVec(new Vec3(1.5, 2, 1.5));
				player.snapTo(feet.x, feet.y, feet.z);
				ReserveSources.awardAnchor(player);
				List<GlobalPos> expected = new ArrayList<>();
				for (BlockPos pos : BlockPos.betweenClosed(new BlockPos(0, 1, 0), new BlockPos(7, 1, 2))) {
					helper.setBlock(pos, Blocks.STONE);
				}
				for (int i = 0; i < 4; i++) {
					BlockPos target = helper.absolutePos(new BlockPos(2 + i, 1, 1));
					player.lookAt(Anchor.EYES, Vec3.atBottomCenterOf(target.above()).add(0, -.01, 0));
					CooldownService.resetAll(player);
					ManaService.fill(player);
					int before = ManaService.centi(player);
					if (i == 3) {
						var base = KeyPressHandler.handle(player, PowerKey.H);
						helper.assertFalse(base.fired().contains(StarRoad.POWER), "base boots refuse the fourth pin");
						helper.assertValueEqual(ManaService.centi(player), before, "base refusal costs nothing");
						tune(helper, "star_road_timed_pins");
					}
					var report = KeyPressHandler.handle(player, PowerKey.H);
					helper.assertTrue(report.fired().contains(StarRoad.POWER), "H sets new owned star: " + report.steps());
					helper.assertValueEqual(before - ManaService.centi(player), 1100, "placement costs 11 Ether");
					helper.assertValueEqual(CooldownService.remainingTicks(player, StarRoad.POWER), 200, "placement locks for 10 s");
					expected.add(GlobalPos.of(player.level().dimension(), target));
					if (expected.size() > 3) expected.removeFirst();
				}
				CooldownService.resetAll(player);
				ManaService.fill(player);
				int mana = ManaService.centi(player);
				helper.assertValueEqual(KeyPressHandler.handle(player, PowerKey.H).outcome(StarRoad.POWER).orElseThrow(),
					DispatchReport.Outcome.REFUSED, "duplicate pin is refused");
				helper.assertValueEqual(ManaService.centi(player), mana, "refusal costs nothing");
				helper.assertTrue(CooldownService.ready(player, StarRoad.POWER), "refusal starts no lock");
				var roundtrip = StarRoadData.CODEC.parse(JsonOps.INSTANCE,
					StarRoadData.CODEC.encodeStart(JsonOps.INSTANCE, data).getOrThrow()).getOrThrow();
				helper.assertValueEqual(data.stars(owner), expected, "fourth pin replaced the oldest");
				helper.assertValueEqual(roundtrip.stars(owner), expected, "pinned points survive serialization");
				long now = helper.getLevel().getServer().overworld().getGameTime();
				roundtrip.expire(now + StarRoadData.LIFETIME - 1);
				helper.assertValueEqual(roundtrip.stars(owner), expected, "unexpired pins remain");
				roundtrip.expire(now + StarRoadData.LIFETIME);
				helper.assertValueEqual(roundtrip.stars(owner), expected.subList(0, 2), "only the new timed pin expires");

				var legacyCodec = Codec.unboundedMap(UUIDUtil.STRING_CODEC, GlobalPos.CODEC.listOf());
				var legacy = StarRoadData.CODEC.parse(JsonOps.INSTANCE,
					legacyCodec.encodeStart(JsonOps.INSTANCE, Map.of(owner, expected)).getOrThrow()).getOrThrow();
				legacy.expire(now);
				helper.assertValueEqual(legacy.stars(owner), expected, "legacy positions load as permanent pins");
				legacy.expire(now + StarRoadData.LIFETIME);
				helper.assertValueEqual(legacy.stars(owner), expected, "legacy pins stay permanent");

				connection = ManaTestUtil.relog(helper, connection);
				var returned = connection.player();
				helper.assertTrue(returned != player && returned.getUUID().equals(owner), "a fresh player entity has rejoined under the same UUID");
				helper.assertValueEqual(data.stars(returned.getUUID()), expected, "all three positions survive the owner's disconnect");
				// The relog fixture clears inventory. Restore the same boots to exercise the saved coordinates.
				returned.setItemSlot(EquipmentSlot.FEET, boots);
				returned.snapTo(feet.x, feet.y, feet.z);
				Vec3 first = Vec3.atBottomCenterOf(expected.getFirst().pos().above());
				returned.lookAt(Anchor.EYES, first.add(0, .3, 0));
				CooldownService.start(PowerContext.of(returned, boots, Powers.grant(boots, StarRoad.POWER).orElseThrow()));
				returned.setShiftKeyDown(true);
				int before = ManaService.centi(returned);
				helper.assertTrue(KeyPressHandler.handle(returned, PowerKey.H).fired().contains(StarRoad.POWER), "remove during placement cooldown");
				helper.assertValueEqual(ManaService.centi(returned), before, Component.literal("removal is free"));
				helper.assertValueEqual(data.stars(owner), expected.subList(1, 3), "the returning player removed only the selected star");
				helper.assertFalse(CooldownService.ready(returned, StarRoad.POWER), "removal preserves placement cooldown");
			} finally {
				for (var point : data.stars(owner)) data.remove(owner, point);
				connection.leave();
			}
		}, "starfall");
		helper.succeed();
	}

	@GameTest
	public void fallingStartsOneFreeLinkOnlyForAdmittedPlayers(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var level = helper.getLevel();
			var server = level.getServer();
			var ownerConnection = TestUtil.connect(helper, "RoadOwner");
			var guestConnection = TestUtil.connect(helper, "RoadGuest");
			var owner = ownerConnection.player();
			var guest = guestConnection.player();
			var data = StarRoadData.get(server);
			var ownerId = owner.getUUID();
			var guestId = guest.getUUID();
			BlockPos start = helper.absolutePos(new BlockPos(2, 1, 2));
			BlockPos next = start.east(4);
			BlockPos further = start.east(6);
			BlockPos foreign = start.south(2);
			var source = GlobalPos.of(level.dimension(), start);
			var target = GlobalPos.of(level.dimension(), next);
			var distant = GlobalPos.of(level.dimension(), further);
			var foreignPoint = GlobalPos.of(level.dimension(), foreign);
			long now = server.overworld().getGameTime();
			try {
				TestUtil.master(helper, "starfall", owner.nameAndId(), 3);
				for (BlockPos block : BlockPos.betweenClosed(start.offset(-1, 0, -1), further.offset(1, 0, 3))) {
					level.setBlockAndUpdate(block, Blocks.STONE.defaultBlockState());
					for (int y = 1; y <= 6; y++) level.setBlockAndUpdate(block.above(y), Blocks.AIR.defaultBlockState());
				}
				data.add(ownerId, source, now, false);
				data.add(ownerId, target, now, false);
				data.add(ownerId, distant, now, false);
				data.add(guestId, foreignPoint, now, false);

				fall(guest, start);
				helper.assertFalse(StarRoad.flying(guest), "unadmitted rider cannot follow the road");
				helper.assertTrue(guest.getDeltaMovement().y > 0, "unadmitted rider still bounces");
				MasterService.allow(server, TestUtil.id("starfall"), guest.nameAndId());
				fall(guest, start);
				helper.assertFalse(StarRoad.flying(guest), "admission alone does not unlock bounce travel");
				tune(helper, "star_road_bounce");

				CombatClock.start(guest);
				fall(guest, start);
				helper.assertFalse(StarRoad.flying(guest), "combat bars admitted riders from the road");
				helper.assertTrue(guest.getDeltaMovement().y > 0, "combat still permits the normal bounce");
				CombatClock.clear(guest);

				level.setBlockAndUpdate(next.above(), Blocks.LAVA.defaultBlockState());
				fall(guest, start);
				helper.assertFalse(StarRoad.flying(guest), "unsafe nearest destination rejects the link");
				helper.assertTrue(guest.getDeltaMovement().y > 0, "unsafe destination leaves the ordinary bounce");
				level.setBlockAndUpdate(next.above(), Blocks.AIR.defaultBlockState());

				helper.assertTrue(StarRoad.pathClear(guest, Vec3.atBottomCenterOf(start.above(2)), Vec3.atBottomCenterOf(next.above())),
					"test fixture has an unobstructed arc");
				int before = ManaService.centi(guest);
				fall(guest, start);
				helper.assertTrue(StarRoad.flying(guest), "admitted guest follows the road without wearing the boots");
				helper.assertTrue(CatchFall.tossed(guest), "the road keeps fall protection");
				helper.assertValueEqual(ManaService.centi(guest), before, "link costs no Ether");

				data.remove(ownerId, target);
				data.remove(ownerId, distant);
				fall(owner, start);
				helper.assertFalse(StarRoad.flying(owner), "a closer foreign pin cannot be a destination");
				helper.assertTrue(owner.getDeltaMovement().y > 0, "isolated pin still bounces its owner");
				data.add(ownerId, target, now, false);
				fall(owner, start);
				helper.assertTrue(StarRoad.flying(owner), "the owner follows the same one-link road");
			} finally {
				CombatClock.clear(guest);
				for (var point : data.stars(ownerId)) data.remove(ownerId, point);
				for (var point : data.stars(guestId)) data.remove(guestId, point);
				ownerConnection.leave();
				guestConnection.leave();
			}
		}, "starfall");
		helper.succeed();
	}

	private static void tune(GameTestHelper helper, String id) {
		helper.assertTrue(MasterService.promote(helper.getLevel().getServer(), TestUtil.id("starfall"), TestUtil.id(id),
			MasterService.PromoteSource.ADMIN, false).changed(), "registered tuning opens on the same boots");
	}

	private static void fall(ServerPlayer player, BlockPos floor) {
		Vec3 feet = Vec3.atBottomCenterOf(floor.above());
		player.setGameMode(GameType.SURVIVAL);
		player.teleportTo(feet.x, feet.y + 6, feet.z);
		CatchFall.forget(player);
		player.setOnGround(false);
		player.setDeltaMovement(Vec3.ZERO);
		player.resetFallDistance();
		CatchFall.tick(player);
		player.snapTo(feet.x, feet.y + 1, feet.z);
		player.fallDistance = 5;
		CatchFall.tick(player);
	}

	@GameTest(maxTicks = 180)
	public void unloadedDestinationRefusesTheArcWithoutAddingATicket(GameTestHelper helper) {
		var level = helper.getLevel();
		var chunks = level.getChunkSource();
		BlockPos start = new BlockPos(521_004, 280, 520_008);
		BlockPos end = start.east(8);
		ChunkPos sourceChunk = ChunkPos.containing(start);
		ChunkPos destinationChunk = ChunkPos.containing(end);
		chunks.addTicketWithRadius(TicketType.FORCED, sourceChunk, 0);
		chunks.addTicketWithRadius(TicketType.FORCED, destinationChunk, 0);
		var player = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		Vec3 from = Vec3.atBottomCenterOf(start);
		Vec3 to = Vec3.atBottomCenterOf(end);
		try {
			level.getChunk(sourceChunk.x(), sourceChunk.z());
			level.getChunk(destinationChunk.x(), destinationChunk.z());
			helper.assertTrue(StarRoad.pathClear(player, from, to), "the unobstructed arc is available when both chunks are loaded");
		} catch (RuntimeException | Error failure) {
			chunks.removeTicketWithRadius(TicketType.FORCED, sourceChunk, 0);
			throw failure;
		} finally {
			chunks.removeTicketWithRadius(TicketType.FORCED, destinationChunk, 0);
		}
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertFalse(level.hasChunkAt(end), "destination chunk is still unloading"))
			.thenExecute(() -> {
				try {
					helper.assertTrue(level.hasChunkAt(start), "the starting chunk remains available");
					helper.assertFalse(StarRoad.pathClear(player, from, to), "the arc is refused at the unloaded edge");
					helper.assertFalse(level.hasChunkAt(end), "validating the arc left the destination unloaded");
				} finally {
					chunks.removeTicketWithRadius(TicketType.FORCED, sourceChunk, 0);
				}
			})
			.thenSucceed();
		helper.runAfterDelay(170, () -> {
			chunks.removeTicketWithRadius(TicketType.FORCED, sourceChunk, 0);
			helper.fail("the destination chunk did not unload in time");
		});
	}
}
