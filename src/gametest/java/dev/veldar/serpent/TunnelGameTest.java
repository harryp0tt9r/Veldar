package dev.veldar.serpent;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import net.minecraft.commands.arguments.EntityAnchorArgument.Anchor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.artifact.Artifacts;
import dev.veldar.block.BlockBreaker;
import dev.veldar.block.BlockGuards;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.crucible.CrucibleBlockEntity;
import dev.veldar.crucible.CrucibleItemStrike;
import dev.veldar.crucible.CrucibleLayout;
import dev.veldar.crucible.PedestalBlockEntity;
import dev.veldar.crystal.CrystalKind;
import dev.veldar.data.HearthData;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.ManaStats;
import dev.veldar.master.MasterService;
import dev.veldar.net.BindweedTargetRequestPayload;
import dev.veldar.net.BindweedTargetViewPayload.Status;
import dev.veldar.path.PathCrawler;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerKey;
import dev.veldar.sign.SignIds;
import dev.veldar.sign.SignService;
import dev.veldar.test.TestUtil;

public final class TunnelGameTest {
	@GameTest(setupTicks = 11)
	public void straightPreservesTheVeinAndNormalMiningStartsVeinHeart(GameTestHelper helper) {
		withMiner(helper, 2, true, (player, scene) -> {
			scene.build(true);
			scene.set(scene.ore().east(), Blocks.IRON_ORE);
			findWall(helper, player);
			activate(helper, player);
			passes(player, 30);
			assertClearance(helper, player, scene, scene.expected(false));
			stand(player, scene.at(6, 0, 0));
			helper.assertTrue(player.gameMode.destroyBlock(scene.ore()), "ordinary mining can reach the intact ore");
			passes(player, 4);
			helper.assertTrue(scene.is(scene.ore().east(), Blocks.AIR), "manual ore mining can still start Vein Heart");
		});
	}

	@GameTest(setupTicks = 12)
	public void detourAroundBedrockReturnsToTheStraight(GameTestHelper helper) {
		withMiner(helper, 2, true, (player, scene) -> {
			scene.build(true);
			scene.column(3, 0, Blocks.BEDROCK);
			findWall(helper, player);
			activate(helper, player);
			passes(player, 50);
			assertClearance(helper, player, scene, scene.expected(true));
			helper.assertTrue(scene.is(scene.at(3, 0, 0), Blocks.BEDROCK) && scene.is(scene.at(3, 1, 0), Blocks.BEDROCK),
				"both levels of the straight obstruction survive");
		});
	}

	@GameTest(setupTicks = 13)
	public void detourCanTurnEarlierWithoutCuttingTheDeadEnd(GameTestHelper helper) {
		withMiner(helper, 2, true, (player, scene) -> {
			scene.build(false);
			scene.column(3, 0, Blocks.BEDROCK);
			scene.column(1, 1, Blocks.TUFF);
			scene.column(4, 1, Blocks.TUFF);
			for (int x = 1; x <= 4; x++) scene.column(x, 2, Blocks.TUFF);
			findWall(helper, player);
			activate(helper, player);
			passes(player, 50);
			Set<BlockPos> expected = new HashSet<>();
			for (int y = 0; y <= 1; y++) {
				expected.add(scene.at(1, y, 0));
				expected.add(scene.at(1, y, 1));
				expected.add(scene.at(4, y, 1));
				for (int x = 1; x <= 4; x++) expected.add(scene.at(x, y, 2));
				for (int x = 4; x <= 6; x++) expected.add(scene.at(x, y, 0));
			}
			assertClearance(helper, player, scene, expected);
			helper.assertTrue(scene.is(scene.at(2, 0, 0), Blocks.STONE), "the discarded straight prefix is never cut");
		});
	}

	@GameTest(setupTicks = 29)
	public void detourRetainsTheAlternativeThatKeepsAFutureStairSupport(GameTestHelper helper) {
		withMiner(helper, 2, true, (player, scene) -> {
			for (BlockPos pos : BlockPos.betweenClosed(scene.at(-2, -1, -1), scene.at(4, 4, 2))) scene.set(pos, Blocks.BEDROCK);
			scene.column(0, 0, Blocks.AIR);
			sculpt(scene, -1, 0, 0, 1);
			sculpt(scene, -1, 1, 0, 2);
			sculpt(scene, 0, 1, 0, 3);
			sculpt(scene, 1, 0, 2, 3);
			sculpt(scene, 1, 1, 2, 3);
			sculpt(scene, 2, 0, 2, 3);
			sculpt(scene, 3, 0, 1, 3);
			BlockPos ore = scene.at(3, 0, 0);
			scene.set(ore, Blocks.IRON_ORE);
			findWall(helper, player);
			activate(helper, player);
			passes(player, 55);

			List<BlockPos> passage = List.of(scene.start(), scene.at(-1, 0, 0), scene.at(-1, 0, 1), scene.at(0, 1, 1),
				scene.at(1, 2, 1), scene.at(1, 2, 0), scene.at(2, 2, 0), scene.at(3, 1, 0));
			for (int i = 1; i < passage.size(); i++) {
				helper.assertTrue(PathCrawler.standable(scene.level(), passage.get(i))
					&& PathCrawler.clearsStep(scene.level(), passage.get(i - 1), passage.get(i)), "the staircase is walkable at step " + i);
			}
			helper.assertTrue(scene.is(scene.at(0, 0, 1), Blocks.STONE), "the shorter start would have removed the future step's floor");
			helper.assertTrue(scene.is(ore, Blocks.IRON_ORE), "the target remains intact as the final step's support");
			helper.assertValueEqual(ManaStats.spentCenti(player.getUUID(), Tunnel.POWER), 1700L, "only the actual stair excavation is charged");
		});
	}

	private static void sculpt(TunnelScene scene, int x, int z, int bottom, int top) {
		for (int y = bottom; y <= top; y++) scene.set(scene.at(x, y, z), Blocks.STONE);
	}

	@GameTest(setupTicks = 14)
	public void noPermittedDetourNeverCutsAndDoesNotSpend(GameTestHelper helper) {
		withMiner(helper, 2, true, (player, scene) -> {
			scene.build(false);
			scene.column(3, 0, Blocks.BEDROCK);
			findWall(helper, player);
			activate(helper, player);
			passes(player, 30);
			assertClearance(helper, player, scene, Set.of());
			helper.assertTrue(BlockBreaker.jobsOf(player).isEmpty(), "blocked orders stop");
		});
	}

	@GameTest(setupTicks = 16)
	public void lateFabricClaimRefundsAndReplansWithoutLosingTheOpenPrefix(GameTestHelper helper) {
		withMiner(helper, 2, true, (player, scene) -> {
			scene.build(true);
			AtomicBoolean denied = new AtomicBoolean();
			UUID owner = player.getUUID();
			BlockPos claimed = scene.at(3, 1, 0);
			PlayerBlockBreakEvents.BEFORE.register((world, who, pos, state, entity) -> {
				if (!who.getUUID().equals(owner) || !pos.equals(claimed)) return true;
				denied.set(true);
				return false;
			});
			findWall(helper, player);
			activate(helper, player);
			passes(player, 50);
			helper.assertTrue(denied.get(), "the claim refused at the vanilla break entry point");
			assertClearance(helper, player, scene, scene.expected(true));
			helper.assertTrue(scene.is(scene.at(3, 1, 0), Blocks.STONE), "the claimed stone survives");
		});
	}

	@GameTest(setupTicks = 18)
	public void newOreProtectionStopsTheWorkAndKeepsPriorCuts(GameTestHelper helper) {
		withMiner(helper, 2, true, (player, scene) -> {
			scene.build(true);
			findWall(helper, player);
			activate(helper, player);
			passes(player, 4);
			Set<BlockPos> cut = scene.cleared();
			helper.assertFalse(cut.isEmpty(), "the order is already excavating");
			BlockGuards.Guard guard = (world, who, pos, state) -> who == player && pos.equals(scene.ore()) ? "tunnel_test" : null;
			BlockGuards.register(BlockGuards.Scope.ZONES, guard);
			try {
				passes(player, 15);
				assertClearance(helper, player, scene, cut);
			} finally {
				BlockGuards.unregister(guard);
			}
		});
	}

	@GameTest(setupTicks = 20)
	public void filterRoundTripInvalidatesThePaidDiscoveryAndAnActiveOrder(GameTestHelper helper) {
		withMiner(helper, 2, true, (player, scene) -> {
			scene.build(true);
			findWall(helper, player);
			choose(helper, player, Optional.of("coal"));
			choose(helper, player, Optional.empty());
			player.setShiftKeyDown(true);
			helper.assertFalse(KeyPressHandler.handle(player, PowerKey.X).fired().contains(Tunnel.POWER),
				"changing the filter back does not restore readiness");
			player.setShiftKeyDown(false);
			CooldownService.resetAll(player);
			findWall(helper, player);
			activate(helper, player);
			passes(player, 4);
			Set<BlockPos> cut = scene.cleared();
			helper.assertFalse(cut.isEmpty(), "the order is already excavating");
			choose(helper, player, Optional.of("coal"));
			passes(player, 15);
			assertClearance(helper, player, scene, cut);
		});
	}

	@GameTest(setupTicks = 22)
	public void windowAndBindweedCancellationKeepTheirKeysWithTheTuning(GameTestHelper helper) {
		withMiner(helper, 3, true, (player, scene) -> {
			scene.build(false);
			scene.set(scene.ore(), Blocks.STONE);
			scene.set(scene.at(2, 0, 0), Blocks.IRON_ORE);
			search(helper, player);
			player.setShiftKeyDown(true);
			var cancel = KeyPressHandler.handle(player, PowerKey.X);
			helper.assertTrue(cancel.fired().contains(Bindweed.POWER) && !cancel.fired().contains(Tunnel.POWER)
				&& !Bindweed.active(player), "modified X still cancels the active trail");
			player.setShiftKeyDown(false);
			CooldownService.resetAll(player);
			findWall(helper, player);
			player.lookAt(Anchor.EYES, Vec3.atCenterOf(scene.at(1, 0, 0)).add(0, -0.35, 0));
			helper.assertTrue(KeyPressHandler.handle(player, PowerKey.H).fired().contains(VeinWindow.POWER),
				"H still opens a thin wall from the same Bindweed discovery");
			passes(player, 4);
			helper.assertTrue(scene.is(scene.at(1, 0, 0), Blocks.AIR) && scene.is(scene.at(2, 0, 0), Blocks.IRON_ORE),
				"the Window cuts its original single block and preserves the ore");
		});
	}

	@GameTest(setupTicks = 24)
	public void tunnelRequiresStageTwoAndTheTuning(GameTestHelper helper) {
		withMiner(helper, 1, false, (player, scene) -> {
			scene.build(false);
			helper.assertFalse(tune(player), "the tuning requires stage II");
			player.setShiftKeyDown(true);
			helper.assertFalse(KeyPressHandler.handle(player, PowerKey.X).fired().contains(Tunnel.POWER), "stage I has no tunnel");
		});
		withMiner(helper, 2, false, (player, scene) -> {
			scene.build(false);
			findWall(helper, player);
			player.setShiftKeyDown(true);
			helper.assertFalse(KeyPressHandler.handle(player, PowerKey.X).fired().contains(Tunnel.POWER), "stage II alone has no tunnel");
			assertClearance(helper, player, scene, Set.of());
		});
	}

	@GameTest(setupTicks = 23)
	public void blockedCompletedPrefixStopsBeforeCuttingMoreStone(GameTestHelper helper) {
		withMiner(helper, 2, true, (player, scene) -> {
			scene.build(false);
			findWall(helper, player);
			activate(helper, player);
			passes(player, 7);
			Set<BlockPos> cut = scene.cleared();
			helper.assertTrue(cut.contains(scene.at(2, 0, 0)), "the confirmed prefix contains multiple cells");
			scene.set(scene.at(1, 0, 0), Blocks.BEDROCK);
			cut.remove(scene.at(1, 0, 0));
			int before = ManaService.centi(player);
			passes(player, 15);
			helper.assertValueEqual(scene.cleared(), cut, "closing an earlier passage cell halts all excavation");
			helper.assertValueEqual(ManaService.centi(player), before, "a newly blocked prefix consumes no more Ether");
			helper.assertTrue(BlockBreaker.jobsOf(player).isEmpty(), "the blocked work is released");
		});
	}

	@GameTest(setupTicks = 25)
	public void filterChangeCancelsEvenWhileABatchWaitsOnTheGlobalBreakBudget(GameTestHelper helper) {
		withMiner(helper, 2, true, (player, scene) -> {
			scene.build(false);
			var connection = TestUtil.connect(helper);
			var other = connection.player();
			try {
				other.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
				other.setGameMode(GameType.CREATIVE);
				stand(other, scene.at(0, 5, 0));
				var tool = TestUtil.framed(helper, Items.DIAMOND_PICKAXE, other.nameAndId());
				other.setItemSlot(EquipmentSlot.MAINHAND, tool);
				List<BlockBreaker.Target> budget = new ArrayList<>();
				for (BlockPos stone : BlockPos.betweenClosed(scene.at(0, 5, 0), scene.at(7, 5, 7))) {
					scene.set(stone, Blocks.STONE);
					budget.add(BlockBreaker.Target.of(scene.level(), stone));
				}
				BlockBreaker.submit(other, Artifacts.data(tool).instance(), 1, 1, BlockBreaker.Plan.of(budget));
				findWall(helper, player);
				activate(helper, player);
				BlockBreaker.runPasses(List.of(other, player), 2);
				helper.assertValueEqual(BlockBreaker.brokenThisPass(), BlockBreaker.BUDGET, "the earlier job used the whole global budget");
				var work = BlockBreaker.jobsOf(player).getFirst();
				helper.assertValueEqual(work.waiting(), 1, "the next tunnel block remains queued");
				Set<BlockPos> cut = scene.cleared();
				choose(helper, player, Optional.of("coal"));
				helper.assertTrue(BlockBreaker.jobsOf(player).isEmpty(), "filter change cancelled the pending batch immediately");
				passes(player, 15);
				assertClearance(helper, player, scene, cut);
			} finally {
				connection.leave();
			}
		});
	}

	@GameTest(setupTicks = 26)
	public void insufficientEtherStopsAfterTheLastAffordableBlock(GameTestHelper helper) {
		withMiner(helper, 2, true, (player, scene) -> {
			scene.build(false);
			findWall(helper, player);
			ManaService.set(player, 250);
			activate(helper, player);
			passes(player, 20);
			assertClearance(helper, player, scene, Set.of(scene.at(1, 0, 0), scene.at(1, 1, 0)));
			helper.assertValueEqual(ManaService.centi(player), 50, "the unaffordable block costs nothing");
		});
	}

	@GameTest(setupTicks = 27)
	public void unloadedHearthProtectsTheSeamWithoutLoadingItsChunk(GameTestHelper helper) {
		withMiner(helper, 3, true, (player, original) -> TestUtil.withHearth(helper, () -> {
			var level = player.level();
			var chunks = level.getChunkSource();
			BlockPos start = null;
			BlockPos hearth = null;
			int originX = original.start().getX() >> 4;
			int originZ = original.start().getZ() >> 4;
			int height = original.start().getY() + 12;
			findEdge:
			for (int x = originX - 8; x <= originX + 8; x++) {
				for (int z = originZ - 8; z <= originZ + 8; z++) {
					if (chunks.getChunkNow(x, z) == null || chunks.getChunkNow(x, z + 1) != null) continue;
					start = new BlockPos(x * 16 + 5, height, z * 16 + 9);
					hearth = new BlockPos(start.getX(), height, (z + 1) * 16);
					break findEdge;
				}
			}
			helper.assertTrue(start != null && hearth != null, "the test region has a loaded edge");
			var scene = new TunnelScene(level, start);
			scene.build(false);
			scene.set(scene.ore(), Blocks.STONE);
			scene.set(scene.at(2, 0, 0), Blocks.IRON_ORE);
			stand(player, scene.start());
			HearthData.get(level.getServer()).restore(Optional.of(GlobalPos.of(level.dimension(), hearth)), Optional.empty());
			findWall(helper, player);
			player.lookAt(Anchor.EYES, Vec3.atCenterOf(scene.at(1, 0, 0)).add(0, -0.35, 0));
			helper.assertFalse(KeyPressHandler.handle(player, PowerKey.H).fired().contains(VeinWindow.POWER),
				"the Window respects the saved Hearth's zone");
			player.setShiftKeyDown(true);
			helper.assertFalse(KeyPressHandler.handle(player, PowerKey.X).fired().contains(Tunnel.POWER),
				"the Tunnel respects the saved Hearth's zone");
			helper.assertTrue(chunks.getChunkNow(hearth.getX() >> 4, hearth.getZ() >> 4) == null,
				"discovery and both activation attempts leave the Hearth chunk unloaded");
			helper.assertTrue(scene.is(scene.at(1, 0, 0), Blocks.STONE), "the seam is left untouched");
		}));
	}

	@GameTest(setupTicks = 28)
	public void crucibleInstallsTheTuningFromSevenPhysicalGifts(GameTestHelper helper) {
		withMiner(helper, 2, false, (player, scene) -> {
			var level = player.level();
			BlockPos center = scene.start().east(2);
			level.setBlockAndUpdate(center, VeldarBlocks.CRUCIBLE.defaultBlockState());
			var crucible = (CrucibleBlockEntity) level.getBlockEntity(center);
			BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(center), Direction.UP, center, false);
			helper.assertTrue(player.gameMode.useItemOn(player, level, player.getMainHandItem(), InteractionHand.MAIN_HAND, hit)
				.consumesAction(), "the owned Poloz is placed at the Crucible");
			var alloy = new ItemStack(VeldarItems.VELADIUM_INGOT);
			var shard = CrystalKind.SERPENTINE.shard();
			var stock = new ItemStack(shard, 7);
			crucible.setStock(player.getUUID(), List.of(stock));
			player.setItemSlot(EquipmentSlot.MAINHAND, alloy.copy());
			player.gameMode.useItemOn(player, level, player.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
			helper.assertTrue(ItemStack.matches(alloy, player.getMainHandItem()), "the retired hand path spends no ingot");
			helper.assertTrue(Artifacts.data(crucible.getItem()).upgrades().isEmpty(), "old stock and an ingot cannot tune");

			List<PedestalBlockEntity> pedestals = new ArrayList<>();
			for (BlockPos offset : CrucibleLayout.LARGE.pedestals()) {
				BlockPos at = center.offset(offset);
				scene.set(at, VeldarBlocks.PEDESTAL);
				pedestals.add((PedestalBlockEntity) level.getBlockEntity(at));
			}
			helper.assertTrue(pedestals.getFirst().placeItem(alloy), "place one ingot");
			for (int i = 1; i < 6; i++) {
				helper.assertTrue(pedestals.get(i).placeItem(new ItemStack(shard)), "place one of five shards");
			}
			player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
			player.setShiftKeyDown(true);
			player.gameMode.useItemOn(player, level, ItemStack.EMPTY, InteractionHand.MAIN_HAND, hit);
			helper.assertTrue(Artifacts.data(crucible.getItem()).upgrades().isEmpty(), "five physical shards are insufficient");
			helper.assertTrue(pedestals.get(6).placeItem(new ItemStack(shard)), "place the sixth shard");
			helper.assertTrue(player.gameMode.useItemOn(player, level, ItemStack.EMPTY, InteractionHand.MAIN_HAND, hit).consumesAction(),
				"seven physical gifts tune the Poloz");
			player.setShiftKeyDown(false);
			helper.assertValueEqual(Artifacts.data(crucible.getItem()).upgrades(), List.of(Tunnel.POWER),
				"the installed ID is already on the center stack");
			helper.assertTrue(pedestals.stream().allMatch(at -> at.getItem().isEmpty()), "exactly the seven gifts were spent");
			helper.assertTrue(ItemStack.matches(stock, crucible.getStock(player.getUUID()).getFirst()), "saved stock stays untouched");
			Vec3 display = CrucibleItemStrike.anchor(crucible, level.getGameTime(), 0);
			player.snapTo(display.x, display.y - player.getEyeHeight() + 0.6, display.z + 2.4);
			player.lookAt(Anchor.EYES, display);
			helper.assertTrue(CrucibleItemStrike.strike(player, center, crucible.strikeRevision()),
				"the owner can retrieve the original pickaxe from the display");
			var drop = TestUtil.itemsNear(helper, new BlockPos(4, 1, 2), 3).stream()
				.filter(entity -> entity.getItem().is(VeldarItems.GREAT_SERPENT)).findFirst().orElseThrow();
			player.setItemSlot(EquipmentSlot.MAINHAND, drop.getItem());
			drop.discard();
			helper.assertTrue(LoadoutService.sounding(player, Tunnel.POWER) != null, "the retrieved pickaxe grants the tuning");
		});
	}

	private static void assertClearance(GameTestHelper helper, ServerPlayer player, TunnelScene scene, Set<BlockPos> expected) {
		helper.assertValueEqual(scene.cleared(), expected, "exact excavation, including floor and head space");
		helper.assertTrue(scene.is(scene.ore(), Blocks.IRON_ORE), "the target remains for manual mining");
		helper.assertValueEqual(ManaStats.spentCenti(player.getUUID(), Tunnel.POWER), 100L * expected.size(),
			"exactly one Ether per successfully cut stone");
	}

	private static void withMiner(GameTestHelper helper, int stage, boolean tuned, MinerCase body) {
		TestUtil.withMasters(helper, () -> {
			var connection = TestUtil.connect(helper);
			var player = connection.player();
			player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
			player.setGameMode(GameType.SURVIVAL);
			var scene = new TunnelScene(helper.getLevel(), helper.absolutePos(new BlockPos(2, 1, 2)));
			stand(player, scene.start());
			player.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", player.nameAndId(), stage));
			if (tuned) helper.assertTrue(tune(player), "admin tuning is available");
			TunnelScene.fillExperiencedReserve(player);
			try {
				body.run(player, scene);
			} finally {
				Bindweed.cancel(player);
				connection.leave();
			}
		}, "great_serpent");
		helper.succeed();
	}

	@FunctionalInterface
	private interface MinerCase {
		void run(ServerPlayer player, TunnelScene scene);
	}

	static boolean tune(ServerPlayer player) {
		return MasterService.promote(player.level().getServer(), TestUtil.id("great_serpent"), Tunnel.POWER,
			MasterService.PromoteSource.ADMIN, false).changed();
	}

	private static void choose(GameTestHelper helper, ServerPlayer player, Optional<String> ore) {
		var artifact = Artifacts.data(player.getMainHandItem());
		var request = new BindweedTargetRequestPayload(UUID.randomUUID(), artifact.instance(), true, ore);
		helper.assertValueEqual(BindweedTargetService.request(player, request).status(), Status.OK, "valid ore selection");
	}

	private static void findWall(GameTestHelper helper, ServerPlayer player) {
		search(helper, player);
		// Run the arrival pass while the test's registry snapshot is in scope, as the scheduler does after ten ticks.
		Bindweed.pass(player, VeldarAttachments.runtime(player).bindweed(), player.level().getServer().getTickCount() + 10);
		helper.assertTrue(SignService.has(player, SignIds.BINDWEED_WALL) && !Bindweed.active(player), "the paid trail reached a hidden seam");
	}

	private static void search(GameTestHelper helper, ServerPlayer player) {
		helper.assertTrue(KeyPressHandler.handle(player, PowerKey.X).fired().contains(Bindweed.POWER)
			&& Bindweed.active(player), "ordinary X starts Bindweed");
	}

	private static void activate(GameTestHelper helper, ServerPlayer player) {
		player.setShiftKeyDown(true);
		helper.assertTrue(KeyPressHandler.handle(player, PowerKey.X).fired().contains(Tunnel.POWER), "Shift + X starts the Tunnel order");
		player.setShiftKeyDown(false);
	}

	private static void passes(ServerPlayer player, int ticks) {
		BlockBreaker.runPasses(List.of(player), ticks);
	}

	private static void stand(ServerPlayer player, BlockPos pos) {
		player.snapTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
	}
}
