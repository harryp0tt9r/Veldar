package dev.veldar.test;

import java.util.UUID;

import dev.veldar.Veldar;
import dev.veldar.access.AccessService;
import dev.veldar.artifact.Artifacts;
import dev.veldar.artifact.OpalData;
import dev.veldar.crucible.CrucibleBlockEntity;
import dev.veldar.crucible.CrucibleLayout;
import dev.veldar.crucible.PedestalBlockEntity;
import dev.veldar.data.MasterRegistry;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarItems;
import dev.veldar.rite.crucible.SmallCrucibleRites;
import dev.veldar.shrine.MasterImprint;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.levelgen.presets.WorldPresets;

@SuppressWarnings("UnstableApiUsage")
public final class MasterForgeClientGameTest implements FabricClientGameTest {
	@Override
	public void runTest(ClientGameTestContext context) {
		TestWorldSave save;
		BlockPos center;
		try (var world = context.worldBuilder().adjustSettings(settings -> {
			settings.setDifficulty(Difficulty.PEACEFUL);
			settings.setWorldType(settings.getNormalPresetList().stream()
				.filter(entry -> entry.preset() != null && entry.preset().is(WorldPresets.FLAT)).findFirst().orElseThrow());
		}).create()) {
			world.getConnection().waitForChunksDownload();
			center = world.getServer().computeOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				player.setGameMode(GameType.SURVIVAL);
				BlockPos pos = player.blockPosition().south(3);
				var level = player.level();
				level.setBlockAndUpdate(pos, VeldarBlocks.CRUCIBLE.defaultBlockState());
				for (BlockPos offset : CrucibleLayout.SMALL.pedestals()) {
					level.setBlockAndUpdate(pos.offset(offset), VeldarBlocks.PEDESTAL.defaultBlockState());
				}
				ItemStack blank = new ItemStack(VeldarItems.MASTER_BLANK);
				blank.set(MasterImprint.MASTER, Veldar.id("dry_wind"));
				check(crucible(player, pos).placeOrdinaryItem(blank), "the base enters the center");
				check(pedestal(player, pos.north(2)).placeItem(new ItemStack(VeldarItems.SWORD_HILT)), "the hilt enters the ring");
				var opal = OpalData.CLEAN.charged().toItem();
				opal.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, Component.literal("Restart opal"));
				check(pedestal(player, pos.south(2)).placeItem(opal), "the charged Opal enters the ring");
				check(SmallCrucibleRites.start(player, crucible(player, pos)), "forge rite starts");
				return pos;
			});
			save = world.getWorldSave();
		}
		UUID instance;
		try (TestSingleplayerContext world = save.open()) {
			world.getConnection().waitForChunksDownload();
			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				check(crucible(player, center).getItem().is(VeldarItems.MASTER_BLANK), "shutdown leaves the unspent blank");
				check(pedestal(player, center.north(2)).getItem().is(VeldarItems.SWORD_HILT), "shutdown leaves the hilt");
				check(OpalData.fromItem(pedestal(player, center.south(2)).getItem()).charge() == OpalData.FULL,
					"shutdown leaves the charged Opal");
				check(MasterRegistry.get(server).instances(Veldar.id("dry_wind")).isEmpty(), "shutdown issues nothing");
				check(SmallCrucibleRites.start(player, crucible(player, center)), "restored inputs can be forged");
			});
			context.waitFor(mc -> mc.level.getBlockEntity(center) instanceof CrucibleBlockEntity cup
				&& cup.getItem().is(VeldarItems.DRY_WIND), 280);
			instance = world.getServer().computeOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				return Artifacts.data(crucible(player, center).getItem()).instance();
			});
		}
		try (TestSingleplayerContext world = save.open()) {
			world.getConnection().waitForChunksDownload();
			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				var cup = crucible(player, center);
				var sword = cup.getItem();
				var data = Artifacts.data(sword);
				check(data != null && data.stage() == 1 && data.instance().equals(instance), "the forged sword survives server restart");
				var entry = AccessService.originalMasterEntry(sword, data, MasterRegistry.get(server));
				check(entry != null && entry.isOwner(player.getUUID()), "the restarted server authenticates the same owner");
				var core = entry.opal().orElseThrow();
				check(core.charge() == OpalData.FULL && core.name().orElseThrow().getString().equals("Restart opal"),
					"the named Opal stays socketed and charged");
				check(pedestal(player, center.north(2)).getItem().isEmpty() && pedestal(player, center.south(2)).getItem().isEmpty(),
					"the completed rite does not restore spent items");
				check(cup.takeItem(player.getUUID(), false).isPresent(), "the owner can collect the restored sword");
			});
		}
	}

	private static CrucibleBlockEntity crucible(ServerPlayer player, BlockPos center) {
		return (CrucibleBlockEntity) player.level().getBlockEntity(center);
	}

	private static PedestalBlockEntity pedestal(ServerPlayer player, BlockPos pos) {
		return (PedestalBlockEntity) player.level().getBlockEntity(pos);
	}

	private static void check(boolean condition, String reason) {
		if (!condition) throw new AssertionError(reason);
	}
}
