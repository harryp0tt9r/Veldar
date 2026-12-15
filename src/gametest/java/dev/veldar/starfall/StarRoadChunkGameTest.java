package dev.veldar.starfall;

import java.util.ArrayList;
import java.util.List;

import com.mojang.serialization.JsonOps;

import net.minecraft.commands.arguments.EntityAnchorArgument.Anchor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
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

import dev.veldar.cooldown.CooldownService;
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
	public void permanentStarsSurviveRelogAndCostNothingToRemove(GameTestHelper helper) {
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
				for (int i = 0; i < 4; i++) {
					BlockPos target = helper.absolutePos(new BlockPos(2 + i, 1, 1));
					helper.getLevel().setBlockAndUpdate(target, Blocks.STONE.defaultBlockState());
					player.lookAt(Anchor.EYES, Vec3.atBottomCenterOf(target.above()).add(0, -.01, 0));
					CooldownService.resetAll(player);
					ManaService.fill(player);
					int before = ManaService.centi(player);
					var report = KeyPressHandler.handle(player, PowerKey.H);
					if (i < 3) {
						helper.assertTrue(report.fired().contains(StarRoad.POWER), "H sets new owned star: " + report.steps());
						helper.assertTrue(ManaService.centi(player) < before, "accepted placement pays");
						expected.add(GlobalPos.of(player.level().dimension(), target));
					} else {
						helper.assertTrue(report.outcome(StarRoad.POWER).orElseThrow() == DispatchReport.Outcome.REFUSED,
							"fourth placement refused");
						helper.assertValueEqual(ManaService.centi(player), before, Component.literal("nothing spent at cap"));
					}
				}
				var roundtrip = StarRoadData.CODEC.parse(JsonOps.INSTANCE,
					StarRoadData.CODEC.encodeStart(JsonOps.INSTANCE, data).getOrThrow()).getOrThrow();
				helper.assertValueEqual(data.stars(owner), expected, "all three stars mark the aimed blocks");
				helper.assertValueEqual(roundtrip.stars(owner), expected, "three saved GlobalPos");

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
