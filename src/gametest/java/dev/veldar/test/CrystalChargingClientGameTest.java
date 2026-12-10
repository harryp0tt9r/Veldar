package dev.veldar.test;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.AABB;

import dev.veldar.crafting.CrystalChargerBlock;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarComponents;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.ManaService;

@SuppressWarnings("UnstableApiUsage")
public final class CrystalChargingClientGameTest implements FabricClientGameTest {
	@Override
	public void runTest(ClientGameTestContext context) {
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
				player.level().setBlockAndUpdate(pos, VeldarBlocks.CRYSTAL_CHARGER.defaultBlockState());
				player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(VeldarItems.CUT_AMBER));
				CrystalChargingGameTest.use(player, pos);
				check(player.getMainHandItem().isEmpty(), "first crystal entered the charger");
				return pos;
			});
			context.waitFor(mc -> mc.level.getBlockState(station).is(VeldarBlocks.CRYSTAL_CHARGER)
				&& mc.level.getBlockState(station).getValue(CrystalChargerBlock.LIT), 60);
			context.waitFor(mc -> mc.level.getBlockState(station).is(VeldarBlocks.CRYSTAL_CHARGER)
				&& !mc.level.getBlockState(station).getValue(CrystalChargerBlock.LIT), 180);
			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				CrystalChargingGameTest.use(player, station);
				ItemStack charged = player.getMainHandItem();
				check(isCharged(charged, VeldarItems.CUT_AMBER), "the first operation finished");
				player.getInventory().setItem(9, charged.copy());

				player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(VeldarItems.CUT_MORION));
				CrystalChargingGameTest.use(player, station);
				check(player.getMainHandItem().isEmpty(), "second crystal entered the charger");
				check(player.level().getBlockState(station).getValue(CrystalChargerBlock.LIT), "second operation is pending");
			});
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
				int remaining = remainingTicks(player, station);
				check(remaining > 0 && remaining <= savedRemaining, "pending slot resumes instead of restarting charge");
			});
			context.waitFor(mc -> mc.level.getBlockState(station).is(VeldarBlocks.CRYSTAL_CHARGER)
				&& !mc.level.getBlockState(station).getValue(CrystalChargerBlock.LIT), 180);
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
		}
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
