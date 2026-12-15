package dev.veldar.test;

import static dev.veldar.test.ThirdPowerClientTestSupport.awaitCooldown;
import static dev.veldar.test.ThirdPowerClientTestSupport.check;
import static dev.veldar.test.ThirdPowerClientTestSupport.give;
import static dev.veldar.test.ThirdPowerClientTestSupport.shot;
import static dev.veldar.test.ThirdPowerClientTestSupport.stand;

import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.skeleton.Skeleton;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

import dev.veldar.Veldar;
import dev.veldar.client.ClientSigns;
import dev.veldar.client.VeldarKeys;
import dev.veldar.drought.Drought;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.ManaService;

/** A normal sword kill prepares the next encounter, then H and X take their usual paths. */
@SuppressWarnings("UnstableApiUsage")
public final class ThirdWeaponClientGameTest implements FabricClientGameTest {
	@Override
	public void runTest(ClientGameTestContext context) {
		try (TestSingleplayerContext world = context.worldBuilder().create()) {
			world.getConnection().waitForChunksRender();
			BlockPos start = prepare(world);
			census(context, world, start);
			atonement(context, world, start.east(6));
			mercy(context, world, start.west(5));
		}
	}

	private static BlockPos prepare(TestSingleplayerContext world) {
		return world.getServer().computeOnServer(server -> {
			server.setDifficulty(Difficulty.NORMAL, true);
			server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set 6000");
			server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "gamerule minecraft:spawn_mobs false");
			var player = world.getConnection().getServerPlayer();
			player.setGameMode(GameType.SURVIVAL);
			BlockPos start = player.blockPosition().above(24);
			for (BlockPos floor : BlockPos.betweenClosed(start.offset(-8, -1, -5), start.offset(10, -1, 14))) {
				player.level().setBlockAndUpdate(floor, Blocks.SMOOTH_SANDSTONE.defaultBlockState());
			}
			give(world, VeldarItems.DRY_WIND, "dry_wind", EquipmentSlot.MAINHAND);
			ChillTestUtil.credits(player, 40);
			ManaService.fill(player);
			return start;
		});
	}

	private static void census(ClientGameTestContext context, TestSingleplayerContext world, BlockPos start) {
		stand(context, world, start);
		Husk first = world.getServer().computeOnServer(server -> {
			Husk husk = husk(world.getConnection().getServerPlayer(), start.south(2));
			husk.setHealth(1);
			return husk;
		});
		lookAtMob(context, VeldarItems.DRY_WIND, start.south(2), first.getId());
		context.getInput().pressKey(options -> options.keyAttack);
		context.waitFor(mc -> mc.level.getEntity(first.getId()) == null || !mc.level.getEntity(first.getId()).isAlive(), 80);
		Husk[] group = world.getServer().computeOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			return new Husk[]{husk(player, start.south(3)), husk(player, start.south(4).east(2)), husk(player, start.south(4).west(2))};
		});
		lookAtMob(context, VeldarItems.DRY_WIND, start.south(3), group[0].getId());
		context.getInput().pressKey(VeldarKeys.THIRD);
		awaitCooldown(context, world, "census");
		world.getServer().runOnServer(server -> {
			for (Husk husk : group) check(Drought.stacks(husk) > 0, "Перекличка prepared each husk for Жажда");
		});
		context.waitTicks(4);
		shot(context, "stage8c_census_of_husks");
		context.getInput().pressKey(VeldarKeys.ABILITY);
		awaitCooldown(context, world, "thirst");
		world.getServer().runOnServer(server -> check(Drought.stacks(group[0]) == 0 && group[0].getHealth() < 20,
			"the real X consumed the preparation and damaged the target"));
	}

	private static void atonement(ClientGameTestContext context, TestSingleplayerContext world, BlockPos start) {
		BlockPos wall = start.south(4).east(2).above();
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			give(world, VeldarItems.SNAKE_TONGUE, "snake_tongue", EquipmentSlot.MAINHAND);
			player.getInventory().setItem(8, new ItemStack(Items.ARROW, 6));
			for (int x = 0; x < 3; x++) {
				for (int y = -1; y <= 1; y++) player.level().setBlockAndUpdate(wall.east(x).above(y), Blocks.STONE_BRICKS.defaultBlockState());
			}
			ManaService.fill(player);
		});
		stand(context, world, start);
		context.getInput().lookAt(wall);
		context.waitFor(mc -> mc.player.getMainHandItem().is(VeldarItems.SNAKE_TONGUE)
			&& mc.hitResult instanceof BlockHitResult hit && hit.getBlockPos().equals(wall), 60);
		context.getInput().holdKey(options -> options.keyUse);
		try {
			context.waitFor(mc -> mc.player.isUsingItem() && mc.player.getTicksUsingItem() >= 20, 60);
		} finally {
			context.getInput().releaseKey(options -> options.keyUse);
		}
		context.waitFor(mc -> sign("atonement_field"), 60);
		Arrow threat = world.getServer().computeOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			var level = player.level();
			Skeleton archer = EntityTypes.SKELETON.create(level, EntitySpawnReason.COMMAND);
			archer.setNoAi(true);
			archer.setPersistenceRequired();
			Vec3 at = Vec3.atBottomCenterOf(start.south(7));
			archer.snapTo(at.x, at.y, at.z);
			level.addFreshEntity(archer);
			Arrow arrow = new Arrow(level, archer, new ItemStack(Items.ARROW), new ItemStack(Items.BOW));
			arrow.snapTo(at.x, at.y + 1.2, at.z - 1);
			arrow.setNoGravity(true);
			arrow.setDeltaMovement(0, 0, -.65);
			level.addFreshEntity(arrow);
			return arrow;
		});
		context.waitTicks(7);
		world.getServer().runOnServer(server -> check(Math.abs(threat.getDeltaMovement().x) >= .25,
			"the hostile arrow turned sideways after the player's real wall impact"));
		context.runOnClient(mc -> mc.player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(wall.west())));
		shot(context, "stage8c_atonement_at_the_passage");
	}

	private static void mercy(ClientGameTestContext context, TestSingleplayerContext world, BlockPos start) {
		stand(context, world, start);
		Husk fallen = world.getServer().computeOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			give(world, VeldarItems.WINDFALL, "windfall", EquipmentSlot.MAINHAND);
			player.getFoodData().setFoodLevel(12);
			ManaService.fill(player);
			Husk source = husk(player, start.south(2));
			source.setHealth(1);
			return source;
		});
		lookAtMob(context, VeldarItems.WINDFALL, start.south(2), fallen.getId());
		context.getInput().pressKey(options -> options.keyAttack);
		context.waitFor(mc -> sign("once_human"), 60);
		world.getServer().runOnServer(server -> world.getConnection().getServerPlayer().setHealth(6));
		context.waitFor(mc -> sign("once_human_mercy") && mc.player.getHealth() == 10, 60);
		context.getInput().lookAt(0F, 38F);
		context.waitTicks(5);
		shot(context, "stage8c_mercy_uses_the_soul");
	}

	private static boolean sign(String path) {
		return ClientSigns.get().stream().anyMatch(shown -> shown.sign().id().equals(Veldar.id(path)));
	}

	private static void lookAtMob(ClientGameTestContext context, Item item, BlockPos cell, int id) {
		context.runOnClient(mc -> mc.player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atBottomCenterOf(cell).add(0, 1.25, 0)));
		context.waitFor(mc -> mc.player.getMainHandItem().is(item)
			&& mc.hitResult instanceof EntityHitResult hit && hit.getEntity().getId() == id, 60);
	}

	private static Husk husk(ServerPlayer player, BlockPos cell) {
		Husk husk = EntityTypes.HUSK.create(player.level(), EntitySpawnReason.COMMAND);
		Vec3 at = Vec3.atBottomCenterOf(cell);
		husk.snapTo(at.x, at.y, at.z);
		husk.setNoAi(true);
		husk.setPersistenceRequired();
		player.level().addFreshEntity(husk);
		return husk;
	}
}
