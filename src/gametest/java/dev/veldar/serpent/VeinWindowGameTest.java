package dev.veldar.serpent;

import java.util.List;

import net.minecraft.commands.arguments.EntityAnchorArgument.Anchor;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.world.level.GameType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.block.BlockBreaker;
import dev.veldar.block.BlockGuards;
import dev.veldar.block.PlacedBlocks;
import dev.veldar.mana.ManaService;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerKey;
import dev.veldar.power.Powers;
import dev.veldar.test.TestUtil;

public class VeinWindowGameTest {
	@GameTest
	public void valuableSearchPrefersDistantExposedOreOverNearbyAndBuriedOre(GameTestHelper helper) {
		var level = helper.getLevel();
		BlockPos iron = helper.absolutePos(new BlockPos(2, 2, 3));
		BlockPos diamond = iron.east(3);
		BlockPos emerald = diamond.north(2);
		for (var side : net.minecraft.core.Direction.values()) {
			level.setBlockAndUpdate(emerald.relative(side), Blocks.STONE.defaultBlockState());
		}
		level.setBlockAndUpdate(iron, Blocks.IRON_ORE.defaultBlockState());
		level.setBlockAndUpdate(iron.south(), Blocks.AIR.defaultBlockState());
		level.setBlockAndUpdate(diamond, Blocks.DIAMOND_ORE.defaultBlockState());
		level.setBlockAndUpdate(diamond.south(), Blocks.AIR.defaultBlockState());
		level.setBlockAndUpdate(emerald, Blocks.EMERALD_ORE.defaultBlockState());
		var ores = BindweedOres.snapshot().matching(entry -> List.of("iron", "diamond", "emerald").contains(entry.getKey()));
		Vec3 origin = Vec3.atCenterOf(iron.south());
		var ordinary = new BindweedSearch(level, origin, 8, ores, false).endpoints();
		helper.assertValueEqual(ordinary.apply(iron.south()).vein().pos(), iron, "the ordinary search still prefers proximity");
		var tuned = new BindweedSearch(level, origin, 8, ores, true).endpoints();
		helper.assertValueEqual(tuned.apply(diamond.south()).vein().pos(), diamond,
			"the most valuable exposed ore takes precedence over the closer iron and the buried emerald");
		helper.succeed();
	}

	@GameTest
	public void windowRechecksOreProtectionBeforeOpeningTheNaturalWall(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var level = helper.getLevel();
			var connection = TestUtil.connect(helper);
			var player = connection.player();
			player.setGameMode(GameType.SURVIVAL);
			player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
			Vec3 feet = helper.absoluteVec(new Vec3(1.5, 1, 2.5));
			player.snapTo(feet.x, feet.y, feet.z);
			try {
				var pickaxe = TestUtil.master(helper, "great_serpent", player.nameAndId(), 3);
				player.setItemSlot(EquipmentSlot.MAINHAND, pickaxe);
				ManaService.fill(player);
				BlockPos wall = helper.absolutePos(new BlockPos(3, 2, 2));
				BlockPos ore = wall.east();
				BlockPos air = wall.west();
				level.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
				level.setBlockAndUpdate(ore, Blocks.IRON_ORE.defaultBlockState());
				level.setBlockAndUpdate(air, Blocks.AIR.defaultBlockState());
				player.lookAt(Anchor.EYES, Vec3.atCenterOf(wall));
				var offer = new BindweedSearch.Endpoint(new BindweedSearch.Vein(ore, BindweedOres.snapshot().ores().get("iron")), air, wall);
				var context = PowerContext.of(player, pickaxe, Powers.grant(pickaxe, Bindweed.POWER).orElseThrow());
				var absent = KeyPressHandler.handle(player, PowerKey.H);
				helper.assertFalse(absent.fired().contains(VeinWindow.POWER), "H needs an endpoint found by Bindweed");
				PlacedBlocks.placed(player, level, wall);
				try {
					VeinWindow.remember(context, offer);
					var built = KeyPressHandler.handle(player, PowerKey.H);
					helper.assertFalse(built.fired().contains(VeinWindow.POWER), "the same facing on placed stone is refused");
				} finally {
					PlacedBlocks.forget(level, wall);
				}

				VeinWindow.remember(context, offer);
				int before = ManaService.centi(player);
				helper.assertTrue(KeyPressHandler.handle(player, PowerKey.H).fired().contains(VeinWindow.POWER), "H queues the exact wall");
				helper.assertValueEqual(BlockBreaker.jobsOf(player).size(), 1, "window queued before the ore was claimed");
				BlockGuards.Guard guard = (world, who, pos, state) ->
					world == level && who == player && pos.equals(ore) ? "test_claim" : null;
				BlockGuards.register(BlockGuards.Scope.ZONES, guard);
				try {
					BlockBreaker.runPasses(List.of(player), 1);
					helper.assertTrue(level.getBlockState(wall).is(Blocks.STONE) && level.getBlockState(ore).is(Blocks.IRON_ORE),
						"the new claim on the ore behind the screen prevents opening it");
					helper.assertValueEqual(ManaService.centi(player), before, "refusing the window costs no Ether");
				} finally {
					BlockGuards.unregister(guard);
				}

				helper.assertTrue(KeyPressHandler.handle(player, PowerKey.H).fired().contains(VeinWindow.POWER),
					"the same discovery is usable after the claim is removed");
				BlockBreaker.runPasses(List.of(player), 1);
				helper.assertTrue(level.getBlockState(wall).isAir() && level.getBlockState(ore).is(Blocks.IRON_ORE),
					"only the one screen block broke through the normal block job");
				helper.assertTrue(ManaService.centi(player) < before, "accepted break charges Ether");
			} finally {
				connection.leave();
			}
		}, "great_serpent");
		helper.succeed();
	}
}
