package dev.veldar.test;

import java.util.List;
import java.util.Optional;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import dev.veldar.Veldar;
import dev.veldar.artifact.OpalData;
import dev.veldar.crafting.CrystalChargerBlock;
import dev.veldar.crafting.WorkbenchMenu;
import dev.veldar.crystal.CrystalKind;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarComponents;
import dev.veldar.item.VeldarItems;
import dev.veldar.izbornik.Knowledge;
import dev.veldar.mana.ManaService;

public final class CrystalChargingGameTest {
	private static final BlockPos STATION = new BlockPos(3, 1, 3);
	private static final int GRID = WorkbenchMenu.CRAFTING_START;
	private static final int SOCKET = WorkbenchMenu.CRYSTAL_START;
	private static final int RESULT = WorkbenchMenu.MAGIC_RESULT;

	@GameTest
	public void fiveExactRecipesAndPowder(GameTestHelper helper) {
		helper.setBlock(STATION, VeldarBlocks.MAGICAL_WORKBENCH);
		var connection = TestUtil.connect(helper);
		try {
			var player = connection.player();
			player.openMenu((MenuProvider) helper.getLevel().getBlockEntity(helper.absolutePos(STATION))).orElseThrow();
			var menu = (WorkbenchMenu) player.containerMenu;
			Knowledge.study(player, Knowledge.CUTTING);
			for (CrystalKind kind : CrystalKind.values()) {
				Item shard = kind.shard();
				Item wrongShard = kind == CrystalKind.AMBER ? CrystalKind.MORION.shard() : CrystalKind.AMBER.shard();
				String name = BuiltInRegistries.ITEM.getKey(shard).getPath().replaceFirst("_shard$", "");
				Item cut = item("cut_" + name);
				ManaService.set(player, 1000);

				// Even six shards in the socket alone still produce powder.
				ItemStack six = new ItemStack(shard, 6);
				helper.assertTrue(menu.getSlot(SOCKET).mayPlace(six), "the registered world shard fits a real socket");
				menu.getSlot(SOCKET).set(six);
				helper.assertFalse(menu.getSlot(SOCKET + 1).mayPlace(six), "a second socket rejects the same kind");
				menu.broadcastChanges();
				helper.assertTrue(menu.quickMoveStack(player, RESULT).is(VeldarItems.CRYSTAL_POWDER), "powder stays reachable");
				helper.assertValueEqual(menu.getSlot(SOCKET).getItem().getCount(), 4, "powder consumes two shards");

				menu.getSlot(GRID).set(new ItemStack(wrongShard));
				menu.getSlot(SOCKET).set(new ItemStack(shard, 5));
				menu.broadcastChanges();
				helper.assertTrue(menu.quickMoveStack(player, RESULT).isEmpty(), "mixed kinds cannot be cut");

				menu.getSlot(GRID).set(new ItemStack(shard));
				menu.getSlot(SOCKET).set(new ItemStack(shard, 4));
				menu.broadcastChanges();
				helper.assertTrue(menu.quickMoveStack(player, RESULT).isEmpty(), "five shards are insufficient");
				helper.assertValueEqual(ManaService.centi(player), 900, "invalid cuts cost no ether");

				menu.getSlot(SOCKET).set(new ItemStack(shard, 5));
				menu.broadcastChanges();
				var crafted = menu.quickMoveStack(player, RESULT);
				helper.assertTrue(crafted.is(cut) && !crafted.has(VeldarComponents.CRYSTAL_CHARGED), "cut craft produces one uncharged crystal");
				helper.assertValueEqual(player.getInventory().countItem(cut), 1, "one output reaches inventory");
				helper.assertTrue(!menu.getSlot(GRID).hasItem() && !menu.getSlot(SOCKET).hasItem(), "cut craft consumes all six");
				helper.assertValueEqual(ManaService.centi(player), 800, "cut craft charges its recipe price once");
			}
		} finally {
			connection.leave();
		}
		helper.succeed();
	}

	@GameTest(maxTicks = 150)
	public void paidInsertChargesOnlyOneCrystal(GameTestHelper helper) {
		helper.setBlock(STATION, VeldarBlocks.CRYSTAL_CHARGER);
		var connection = TestUtil.connect(helper);
		try {
			var player = connection.player();
			player.setGameMode(GameType.SURVIVAL);
			player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DIAMOND));
			ManaService.set(player, 1000);
			use(player, helper.absolutePos(STATION));
			helper.assertBlockProperty(STATION, CrystalChargerBlock.LIT, false);
			helper.assertValueEqual(ManaService.centi(player), 1000, "unrelated item costs nothing");

			player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(VeldarItems.CUT_AMBER, 2));
			ManaService.set(player, 0);
			use(player, helper.absolutePos(STATION));
			helper.assertBlockProperty(STATION, CrystalChargerBlock.LIT, false);
			helper.assertValueEqual(player.getMainHandItem().getCount(), 2, "insufficient ether leaves stack untouched");

			ManaService.set(player, 1000);
			use(player, helper.absolutePos(STATION));
			helper.assertBlockProperty(STATION, CrystalChargerBlock.LIT, true);
			helper.assertValueEqual(player.getMainHandItem().getCount(), 1, "only one item enters the slot");
			helper.assertValueEqual(ManaService.centi(player), 875, "successful insert pays the configured price");
			use(player, helper.absolutePos(STATION));
			helper.assertValueEqual(player.getMainHandItem().getCount(), 1, "occupied slot refuses second insertion");
			helper.assertValueEqual(ManaService.centi(player), 875, "occupied slot costs nothing");
		} finally {
			connection.leave();
		}

		helper.runAfterDelay(80, () -> helper.assertBlockProperty(STATION, CrystalChargerBlock.LIT, true));
		helper.runAfterDelay(103, () -> {
			helper.assertBlockProperty(STATION, CrystalChargerBlock.LIT, false);
			var second = TestUtil.connect(helper);
			try {
				var player = second.player();
				player.setGameMode(GameType.SURVIVAL);
				ManaService.set(player, 1000);
				use(player, helper.absolutePos(STATION));
				helper.assertTrue(player.getMainHandItem().is(VeldarItems.CUT_AMBER)
					&& player.getMainHandItem().has(VeldarComponents.CRYSTAL_CHARGED), "empty main hand takes the charged crystal");
				use(player, helper.absolutePos(STATION));
				helper.assertBlockProperty(STATION, CrystalChargerBlock.LIT, false);
				helper.assertValueEqual(ManaService.centi(player), 1000, "a charged crystal costs nothing");
				helper.assertTrue(player.getMainHandItem().has(VeldarComponents.CRYSTAL_CHARGED), "the crystal stays charged after refusal");
			} finally {
				second.leave();
			}
			helper.succeed();
		});
	}

	@GameTest
	public void tallChargerRequiresClearanceAndItsHalvesShareOneCrystal(GameTestHelper helper) {
		var connection = TestUtil.connect(helper);
		try {
			var player = connection.player();
			player.setGameMode(GameType.SURVIVAL);
			var level = helper.getLevel();
			BlockPos pos = helper.absolutePos(STATION);
			helper.setBlock(STATION.above(), Blocks.STONE);
			ItemStack station = new ItemStack(VeldarItems.CRYSTAL_CHARGER);
			var item = (BlockItem) station.getItem();
			var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
			helper.assertFalse(item.place(new BlockPlaceContext(player, InteractionHand.MAIN_HAND, station, hit)).consumesAction(),
				"an occupied upper cell prevents placement");
			helper.assertValueEqual(station.getCount(), 1, "failed placement keeps the item");
			helper.assertBlockPresent(Blocks.STONE, STATION.above());

			helper.setBlock(STATION.above(), Blocks.AIR);
			helper.assertTrue(item.place(new BlockPlaceContext(player, InteractionHand.MAIN_HAND, station, hit)).consumesAction(),
				"placement reserves both cells");
			helper.assertBlockProperty(STATION, CrystalChargerBlock.HALF, DoubleBlockHalf.LOWER);
			helper.assertBlockProperty(STATION.above(), CrystalChargerBlock.HALF, DoubleBlockHalf.UPPER);
			helper.assertTrue(level.getBlockEntity(pos.above()) == null, "only the base has an inventory");

			ManaService.set(player, 1000);
			player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(VeldarItems.CUT_AMBER));
			use(player, pos.above());
			helper.assertTrue(player.getMainHandItem().isEmpty(), "the upper half accepts a crystal into the base");
			helper.assertBlockProperty(STATION, CrystalChargerBlock.LIT, true);
			helper.assertBlockProperty(STATION.above(), CrystalChargerBlock.LIT, true);
			level.destroyBlock(pos.above(), true);
			helper.assertBlockPresent(Blocks.AIR, STATION);
			helper.assertBlockPresent(Blocks.AIR, STATION.above());
			helper.assertItemEntityCountIs(VeldarItems.CRYSTAL_CHARGER, STATION, 3, 1);
			helper.assertItemEntityCountIs(VeldarItems.CUT_AMBER, STATION, 3, 1);
		} finally {
			connection.leave();
		}
		helper.succeed();
	}

	@GameTest(maxTicks = 230)
	public void opalsChargeWithoutEtherAndKeepTheirContents(GameTestHelper helper) {
		BlockPos other = STATION.east(2);
		helper.setBlock(STATION, VeldarBlocks.CRYSTAL_CHARGER);
		helper.setBlock(other, VeldarBlocks.CRYSTAL_CHARGER);
		OpalData partial = new OpalData(Optional.of(Veldar.id("shovel")), List.of(Veldar.id("wide_dig")), 17,
			Optional.of(Component.literal("Family Opal")));
		var connection = TestUtil.connect(helper);
		try {
			var player = connection.player();
			player.setGameMode(GameType.SURVIVAL);
			ManaService.set(player, 0);
			player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(VeldarItems.OPAL, 16));
			helper.assertTrue(use(player, helper.absolutePos(STATION)).consumesAction(), "clean Opal enters with zero ether");
			helper.assertTrue(player.getMainHandItem().getCount() == 15
				&& OpalData.fromItem(player.getMainHandItem()).equals(OpalData.CLEAN), "charging takes one core from the stack");
			player.setItemInHand(InteractionHand.MAIN_HAND, partial.toItem());
			helper.assertTrue(use(player, helper.absolutePos(other)).consumesAction(), "partly charged Opal enters with zero ether");
			helper.assertTrue(player.getMainHandItem().isEmpty(), "one Opal is held by each charger");
			helper.assertValueEqual(ManaService.centi(player), 0, "no ether was spent");
		} finally {
			connection.leave();
		}
		helper.runAfterDelay(105, () -> {
			helper.assertBlockProperty(STATION, CrystalChargerBlock.LIT, true);
			helper.assertBlockProperty(other, CrystalChargerBlock.LIT, true);
		});
		helper.runAfterDelay(203, () -> {
			helper.assertBlockProperty(STATION, CrystalChargerBlock.LIT, false);
			helper.assertBlockProperty(other, CrystalChargerBlock.LIT, false);
			var taker = TestUtil.connect(helper);
			try {
				var player = taker.player();
				use(player, helper.absolutePos(STATION));
				helper.assertValueEqual(OpalData.fromItem(player.getMainHandItem()), OpalData.CLEAN.charged(),
					"first charge fills the clean core");
				player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
				use(player, helper.absolutePos(other));
				helper.assertValueEqual(OpalData.fromItem(player.getMainHandItem()), partial.charged(),
					"recharge fills the core and preserves name, typing and tuning");
				helper.assertFalse(use(player, helper.absolutePos(other)).consumesAction(), "full cores are not reinserted");
			} finally {
				taker.leave();
			}
			helper.succeed();
		});
	}

	static InteractionResult use(ServerPlayer player, BlockPos pos) {
		return player.gameMode.useItemOn(player, player.level(), player.getMainHandItem(), InteractionHand.MAIN_HAND,
			new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false));
	}

	private static Item item(String id) {
		return BuiltInRegistries.ITEM.get(Veldar.id(id)).orElseThrow().value();
	}
}
