package dev.veldar.test;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.AABB;

import dev.veldar.crafting.CrystalChargerBlock;
import dev.veldar.crafting.CrystalChargerBlockEntity;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarComponents;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.ManaService;

@SuppressWarnings("UnstableApiUsage")
public final class CrystalChargingClientGameTest implements FabricClientGameTest {
	private static final int AMBER_COLOR = 0xf2a547;
	private static final int MORION_COLOR = 0x8e71a9;

	@Override
	public void runTest(ClientGameTestContext context) {
		boolean hidden = context.computeOnClient(mc -> mc.gui.hud.isHidden());
		if (!hidden) context.runOnClient(mc -> mc.gui.hud.toggle());
		try {
			testCharger(context);
		} finally {
			if (!hidden) context.runOnClient(mc -> mc.gui.hud.toggle());
		}
	}

	private static void testCharger(ClientGameTestContext context) {
		TestWorldSave save;
		BlockPos station;
		int savedRemaining;
		try (var world = context.worldBuilder().adjustSettings(settings -> settings.setWorldType(settings.getNormalPresetList().stream()
			.filter(entry -> entry.preset() != null && entry.preset().is(WorldPresets.FLAT)).findFirst().orElseThrow())).create()) {
			world.getConnection().waitForChunksDownload();
			station = world.getServer().computeOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				player.setGameMode(GameType.SURVIVAL);
				ManaService.fill(player);
				BlockPos pos = player.blockPosition().south(2);
				player.teleportTo(pos.getX() + 1.5, pos.getY(), pos.getZ() - 1.5);
				player.level().setBlockAndUpdate(pos, VeldarBlocks.CRYSTAL_CHARGER.defaultBlockState());
				player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(VeldarItems.CUT_AMBER));
				CrystalChargingGameTest.use(player, pos);
				check(player.getMainHandItem().isEmpty(), "first crystal entered the charger");
				return pos;
			});
			waitForAppearance(context, station, AMBER_COLOR, true, 60);
			context.getInput().lookAt(26.565F, 14);
			context.waitFor(mc -> {
				var upper = mc.level.getBlockState(station.above());
				return upper.is(VeldarBlocks.CRYSTAL_CHARGER) && upper.getValue(CrystalChargerBlock.HALF) == DoubleBlockHalf.UPPER;
			}, 60);
			world.getConnection().waitForChunksRender();
			context.waitTicks(4);
			context.takeScreenshot("crystal_charger_amber_active");
			waitForAppearance(context, station, AMBER_COLOR, false, 180);
			context.waitTicks(3);
			context.takeScreenshot("crystal_charger_amber_ready");
			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				CrystalChargingGameTest.use(player, station);
				ItemStack charged = player.getMainHandItem();
				check(isCharged(charged, VeldarItems.CUT_AMBER), "the first operation finished");
				player.getInventory().setItem(9, charged.copy());
				player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
			});
			waitForAppearance(context, station, 0, false, 60);
			context.takeScreenshot("crystal_charger_empty");
			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(VeldarItems.CUT_MORION));
				CrystalChargingGameTest.use(player, station);
				check(player.getMainHandItem().isEmpty(), "second crystal entered the charger");
				check(player.level().getBlockState(station).getValue(CrystalChargerBlock.LIT), "second operation is pending");
			});
			waitForAppearance(context, station, MORION_COLOR, true, 60);
			context.takeScreenshot("crystal_charger_morion_active");
			context.waitTicks(25);
			savedRemaining = world.getServer().computeOnServer(server -> {
				int remaining = remainingTicks(world.getConnection().getServerPlayer(), station);
				check(remaining > 0 && remaining < 100, "partially charged slot is saved");
				return remaining;
			});
			save = world.getWorldSave();
		}

		// Closing singleplayer saves the world and player and stops the server. Reopening starts a new server and rejoins.
		try (var world = save.open()) {
			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				check(isCharged(player.getInventory().getItem(9), VeldarItems.CUT_AMBER), "charged stack survives save and rejoin");
				check(player.level().getBlockState(station).getValue(CrystalChargerBlock.LIT), "pending slot survives restart");
				check(player.level().getBlockState(station.above()).getValue(CrystalChargerBlock.HALF) == DoubleBlockHalf.UPPER,
					"the upgraded upper half survives the restart");
				int remaining = remainingTicks(player, station);
				check(remaining > 0 && remaining <= savedRemaining, "pending slot resumes instead of restarting charge");
			});
			waitForAppearance(context, station, MORION_COLOR, false, 180);
			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				var level = player.level();
				level.destroyBlock(station, true);
				assertDrop(level, station, VeldarItems.CUT_MORION, true);
				level.setBlockAndUpdate(station, VeldarBlocks.CRYSTAL_CHARGER.defaultBlockState());
				player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(VeldarItems.CUT_JACINTH));
				CrystalChargingGameTest.use(player, station);
				check(player.getMainHandItem().isEmpty(), "replacement station starts empty");
				level.destroyBlock(station, true);
				assertDrop(level, station, VeldarItems.CUT_JACINTH, false);
			});
			// Frame the row beyond the item drops and break particles from the previous station.
			checkLanternColors(context, world, station.south(10));
		}
	}

	private static void checkLanternColors(ClientGameTestContext context, TestSingleplayerContext world, BlockPos center) {
		Item[] cuts = {VeldarItems.CUT_JACINTH, VeldarItems.CUT_AMBER, VeldarItems.CUT_SERPENTINE,
			VeldarItems.CUT_ROCK_CRYSTAL, VeldarItems.CUT_MORION};
		int[] colors = {0xe16e6a, AMBER_COLOR, 0xa2bb68, 0xa9d7ea, MORION_COLOR};
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), "time set midnight");
			player.teleportTo(center.getX() + .5, center.getY(), center.getZ() - 4.5);
			for (int i = 0; i < cuts.length; i++) {
				BlockPos pos = center.east((i - 2) * 2);
				player.level().setBlockAndUpdate(pos, VeldarBlocks.CRYSTAL_CHARGER.defaultBlockState());
				ManaService.fill(player);
				player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(cuts[i]));
				CrystalChargingGameTest.use(player, pos);
			}
		});
		for (int i = 0; i < colors.length; i++) {
			waitForAppearance(context, center.east((i - 2) * 2), colors[i], true, 60);
		}
		context.getInput().lookAt(0, 7);
		world.getConnection().waitForChunksRender();
		context.waitTicks(5);
		context.takeScreenshot("crystal_charger_five_colors");
		CrystalGallery.verify(context, world, center, cuts);
	}

	private static void waitForAppearance(ClientGameTestContext context, BlockPos pos, int color, boolean lit, int ticks) {
		context.waitFor(mc -> mc.level != null && mc.level.getBlockEntity(pos) instanceof CrystalChargerBlockEntity charger
			&& charger.crystalColor() == color && charger.getBlockState().getValue(CrystalChargerBlock.LIT) == lit, ticks);
	}

	private static int remainingTicks(ServerPlayer player, BlockPos pos) {
		var level = player.level();
		return level.getBlockEntity(pos).saveWithFullMetadata(level.registryAccess()).getIntOr("remaining_ticks", 0);
	}

	private static boolean isCharged(ItemStack stack, Item item) {
		return stack.is(item) && stack.getCount() == 1 && stack.has(VeldarComponents.CRYSTAL_CHARGED);
	}

	private static void assertDrop(ServerLevel level, BlockPos pos, Item item, boolean charged) {
		var drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(1.0), e -> e.getItem().is(item));
		check(drops.size() == 1 && drops.getFirst().getItem().getCount() == 1, "station drops exactly one crystal");
		check(drops.getFirst().getItem().has(VeldarComponents.CRYSTAL_CHARGED) == charged, "destroyed station preserves actual charge state");
	}

	private static void check(boolean condition, String reason) {
		if (!condition) throw new AssertionError(reason);
	}
}
