package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;

import com.mojang.authlib.GameProfile;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RespawnAnchorBlock;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.data.ManaGrowth;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.mana.ManaRules;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.reserve.CampId;
import dev.veldar.mana.reserve.ReserveChange;
import dev.veldar.mana.reserve.ReserveSource;
import dev.veldar.mana.reserve.ReserveSources;

public class ReserveSourcesGameTest {
	@GameTest
	public void reserveMatrixAndSoloRoutes(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer player = ManaTestUtil.survivor(helper);
			try {
				for (int tier = 0; tier <= 3; tier++) {
					player.getInventory().clearContent();
					if (tier > 0) player.getInventory().setItem(20, ManaTestUtil.tiered(helper, "dry_wind", player.nameAndId(), 1, tier));
					for (int camps = 0; camps <= 4; camps++) {
						for (int anchor = 0; anchor <= 1; anchor++) {
							ManaGrowth growth = new ManaGrowth(false, false, false, false, camps(camps), anchor == 1, List.of());
							player.setAttached(VeldarAttachments.MANA_GROWTH, growth);
							int expected = 10 + 3 * tier + 3 * camps + 5 * anchor;
							helper.assertValueEqual(ManaRules.reserve(player), expected,
								Component.literal("tier=" + tier + ", camps=" + camps + ", anchor=" + anchor));
							helper.assertValueEqual(ManaRules.breakdown(player).growth(), 3 * camps + 5 * anchor,
								Component.literal("growth breakdown"));
						}
					}
					int withoutAnchor = 4 - tier;
					int withAnchor = 3 - tier;
					player.setAttached(VeldarAttachments.MANA_GROWTH, new ManaGrowth(true, false, false, false, camps(withoutAnchor), false, List.of()));
					helper.assertTrue(ManaRules.reserve(player) >= 30, "solo route without anchor at tier " + tier);
					player.setAttached(VeldarAttachments.MANA_GROWTH, new ManaGrowth(true, false, false, false, camps(withAnchor), true, List.of()));
					helper.assertTrue(ManaRules.reserve(player) >= 30, "solo route with anchor at tier " + tier);
				}
			} finally {
				player.removeAttached(VeldarAttachments.MANA_GROWTH);
				ManaTestUtil.done(player);
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void campAndAnchorAwardsArePersistentAndIdempotent(GameTestHelper helper) {
		FakePlayer player = ManaTestUtil.survivor(helper);
		try (ManaTestUtil.Rig ignored = new ManaTestUtil.Rig()) {
			CampId first = camp(0, 0);
			int ether = ManaService.centi(player);
			helper.assertValueEqual(ReserveSources.awardCamp(player, first), ReserveChange.CHANGED, Component.literal("first camp"));
			ManaGrowth awarded = VeldarAttachments.growth(player);
			helper.assertValueEqual(ManaService.centi(player), ether, Component.literal("new depth stays empty"));
			helper.assertValueEqual(ReserveSources.awardCamp(player, first), ReserveChange.UNCHANGED, Component.literal("same structure start"));
			helper.assertTrue(awarded == VeldarAttachments.growth(player), "repeat does not replace or dirty the attachment");
			helper.assertValueEqual(ReserveSources.awardCamp(player, camp(1, 0)), ReserveChange.CHANGED, Component.literal("different start"));
			helper.assertValueEqual(ReserveSources.awardCamp(player, new CampId(Level.NETHER, new ChunkPos(1, 0))), ReserveChange.CHANGED,
				Component.literal("same chunk in another dimension"));
			helper.assertValueEqual(ReserveSources.awardCamp(player, camp(2, 0)), ReserveChange.CHANGED, Component.literal("fourth camp"));
			ManaGrowth full = VeldarAttachments.growth(player);
			helper.assertValueEqual(ReserveSources.awardCamp(player, camp(3, 0)), ReserveChange.UNCHANGED, Component.literal("fifth camp gives nothing"));
			helper.assertTrue(full == VeldarAttachments.growth(player), "fifth camp leaves all four identities intact");
			helper.assertValueEqual(ReserveSources.awardAnchor(player), ReserveChange.CHANGED, Component.literal("anchor"));
			ManaGrowth anchored = VeldarAttachments.growth(player);
			helper.assertValueEqual(ReserveSources.awardAnchor(player), ReserveChange.UNCHANGED, Component.literal("anchor repeat"));
			helper.assertTrue(anchored == VeldarAttachments.growth(player), "anchor repeat is clean");
			ManaGrowth restored = TestUtil.nbtRoundTrip(helper, ManaGrowth.CODEC, anchored);
			helper.assertValueEqual(restored, anchored, Component.literal("restart model"));
			helper.assertValueEqual(ReserveSources.growth(restored), 17, Component.literal("four camps and anchor after restart"));
		} finally {
			player.removeAttached(VeldarAttachments.MANA_GROWTH);
			ManaTestUtil.done(player);
		}
		helper.succeed();
	}

	@GameTest
	public void codecReadsOldDataAndWritesDeterministicCamps(GameTestHelper helper) {
		helper.assertValueEqual(ManaGrowth.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{\"awakening\":true}")).getOrThrow(),
			new ManaGrowth(true, false, false, false), Component.literal("0.3.3 data defaults"));
		ManaGrowth growth = new ManaGrowth(false, false, false, false, List.of(camp(2, 3), camp(-1, 4)), true, List.of());
		String encoded = ManaGrowth.CODEC.encodeStart(JsonOps.INSTANCE, growth).getOrThrow().toString();
		helper.assertValueEqual(encoded, ManaGrowth.CODEC.encodeStart(JsonOps.INSTANCE,
			new ManaGrowth(false, false, false, false, List.of(camp(-1, 4), camp(2, 3)), true, List.of())).getOrThrow().toString(),
			Component.literal("sorted camps and stable encode"));
		helper.assertValueEqual(TestUtil.nbtRoundTrip(helper, ManaGrowth.CODEC, growth), growth, Component.literal("NBT round trip"));
		helper.succeed();
	}

	@GameTest
	public void typedStageSourceAwardsOncePerInstance(GameTestHelper helper) {
		ReserveSource stageTwo = new ReserveSource(TestUtil.id("test_stage_two"), 8);
		ReserveSources.register(stageTwo);
		UUID instance = UUID.randomUUID();
		FakePlayer player = ManaTestUtil.survivor(helper);
		try (ManaTestUtil.Rig ignored = new ManaTestUtil.Rig()) {
			int ether = ManaService.centi(player);
			helper.assertValueEqual(ReserveSources.award(player, stageTwo, instance), ReserveChange.CHANGED, Component.literal("stage source"));
			ManaGrowth awarded = VeldarAttachments.growth(player);
			helper.assertValueEqual(ManaRules.reserve(player), 18, Component.literal("+8 reserve"));
			helper.assertValueEqual(ManaService.centi(player), ether, Component.literal("+8 does not fill Ether"));
			helper.assertValueEqual(ReserveSources.award(player, stageTwo, instance), ReserveChange.UNCHANGED, Component.literal("same instance repeat"));
			helper.assertTrue(awarded == VeldarAttachments.growth(player), "same instance repeat is clean");
			helper.assertValueEqual(ReserveSources.award(player, stageTwo, UUID.randomUUID()), ReserveChange.CHANGED,
				Component.literal("another genuine instance has its own receipt"));
			ManaGrowth restored = TestUtil.nbtRoundTrip(helper, ManaGrowth.CODEC, VeldarAttachments.growth(player));
			helper.assertValueEqual(ReserveSources.growth(restored), 16, Component.literal("typed credits survive restart"));
		} finally {
			player.removeAttached(VeldarAttachments.MANA_GROWTH);
			ManaTestUtil.done(player);
		}
		helper.succeed();
	}

	@GameTest
	public void campsAndAnchorSurviveRealRelog(GameTestHelper helper) {
		try (ManaTestUtil.Rig ignored = new ManaTestUtil.Rig()) {
			TestUtil.Connected connected = TestUtil.connect(helper);
			connected.player().setAttached(VeldarAttachments.MANA_GROWTH, growth(2, true));
			TestUtil.Connected back = ManaTestUtil.relog(helper, connected);
			try {
				helper.assertValueEqual(VeldarAttachments.growth(back.player()), growth(2, true), Component.literal("persistent fields after relog"));
				helper.assertValueEqual(ManaRules.reserve(back.player()), 21, Component.literal("10 + 2 camps + anchor"));
			} finally {
				back.player().removeAttached(VeldarAttachments.MANA_GROWTH);
				back.leave();
			}
		}
		helper.succeed();
	}

	@GameTest
	public void chargedAnchorHoldConsumesOneChargeOnce(GameTestHelper helper) {
		ServerLevel nether = helper.getLevel().getServer().getLevel(Level.NETHER);
		BlockPos pos = new BlockPos(1000, 70, 1000);
		nether.setBlock(pos, Blocks.RESPAWN_ANCHOR.defaultBlockState().setValue(RespawnAnchorBlock.CHARGE, 4), 3);
		net.minecraft.server.players.NameAndId who = TestUtil.player();
		FakePlayer player = FakePlayer.get(nether, new GameProfile(who.id(), who.name()));
		player.setGameMode(GameType.SURVIVAL);
		player.snapTo(pos.getX() + 1.5, pos.getY(), pos.getZ() + 0.5);
		player.setShiftKeyDown(true);
		try (ManaTestUtil.Rig ignored = new ManaTestUtil.Rig()) {
			helper.assertTrue(dev.veldar.mana.reserve.ReserveRites.attemptAnchor(player, pos).consumesAction(), "charged anchor accepts the hold");
			for (int tick = 0; tick < 99; tick++) dev.veldar.mana.reserve.ReserveRites.tickAnchor(player);
			helper.assertFalse(VeldarAttachments.growth(player).anchor(), "99 ticks is not five seconds");
			dev.veldar.mana.reserve.ReserveRites.tickAnchor(player);
			helper.assertTrue(VeldarAttachments.growth(player).anchor(), "100 ticks awards the anchor");
			helper.assertValueEqual(nether.getBlockState(pos).getValue(RespawnAnchorBlock.CHARGE), 3, Component.literal("exactly one charge"));
			dev.veldar.mana.reserve.ReserveRites.attemptAnchor(player, pos);
			for (int tick = 0; tick < 120; tick++) dev.veldar.mana.reserve.ReserveRites.tickAnchor(player);
			helper.assertValueEqual(nether.getBlockState(pos).getValue(RespawnAnchorBlock.CHARGE), 3, Component.literal("repeat consumes nothing"));
		} finally {
			dev.veldar.mana.reserve.ReserveRites.forget(player.getUUID());
			player.setShiftKeyDown(false);
			player.removeAttached(VeldarAttachments.MANA_GROWTH);
			ManaTestUtil.done(player);
			nether.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
		}
		helper.succeed();
	}

	private static ManaGrowth growth(int camps, boolean anchor) {
		return new ManaGrowth(false, false, false, false, camps(camps), anchor, List.of());
	}

	private static List<CampId> camps(int count) {
		List<CampId> camps = new ArrayList<>();
		for (int i = 0; i < count; i++) camps.add(camp(i, 0));
		return camps;
	}

	private static CampId camp(int x, int z) {
		return new CampId(Level.OVERWORLD, new ChunkPos(x, z));
	}
}
