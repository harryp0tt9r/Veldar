package dev.veldar.test;

import static dev.veldar.test.ThirdPowerClientTestSupport.pressAndExpect;
import static dev.veldar.test.ThirdPowerClientTestSupport.pressPower;
import static dev.veldar.test.ThirdPowerClientTestSupport.check;
import static dev.veldar.test.ThirdPowerClientTestSupport.give;
import static dev.veldar.test.ThirdPowerClientTestSupport.shot;
import static dev.veldar.test.ThirdPowerClientTestSupport.stand;

import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.animal.wolf.Wolf;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

import dev.veldar.Veldar;
import dev.veldar.client.ClientSigns;
import dev.veldar.client.VeldarKeys;
import dev.veldar.combat.CombatClock;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.ManaService;
import eu.pb4.graves.GravesApi;
import eu.pb4.graves.grave.GraveState;
import eu.pb4.graves.registry.GravesRegistry;

/** Surety for a tamed wolf and a candle at the same player's PvE obelisk. */
@SuppressWarnings("UnstableApiUsage")
public final class ThirdRescueClientGameTest implements FabricClientGameTest {
	@Override
	public void runTest(ClientGameTestContext context) {
		try (TestSingleplayerContext world = context.worldBuilder().create()) {
			world.getConnection().waitForChunksRender();
			Scene scene = prepare(world);
			protectWolf(context, world, scene);
			lightCandle(context, world, scene);
		}
	}

	private record Scene(BlockPos start, Wolf wolf, Husk husk) {
	}

	private static Scene prepare(TestSingleplayerContext world) {
		return world.getServer().computeOnServer(server -> {
			server.setDifficulty(Difficulty.NORMAL, true);
			server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set 11500");
			server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "gamerule minecraft:spawn_mobs false");
			var player = world.getConnection().getServerPlayer();
			player.setGameMode(GameType.SURVIVAL);
			var level = player.level();
			BlockPos start = player.blockPosition().above(24);
			for (BlockPos floor : BlockPos.betweenClosed(start.offset(-10, -1, -9), start.offset(10, -1, 16))) {
				level.setBlockAndUpdate(floor, Blocks.POLISHED_DEEPSLATE.defaultBlockState());
			}
			give(world, VeldarItems.IRON_HEART, "iron_heart", EquipmentSlot.CHEST);
			ChillTestUtil.credits(player, 40);
			ManaService.fill(player);
			Wolf wolf = EntityTypes.WOLF.create(level, EntitySpawnReason.COMMAND);
			Vec3 petAt = Vec3.atBottomCenterOf(start.south(3));
			wolf.snapTo(petAt.x, petAt.y, petAt.z);
			wolf.tame(player);
			wolf.setNoAi(true);
			level.addFreshEntity(wolf);
			Husk husk = EntityTypes.HUSK.create(level, EntitySpawnReason.COMMAND);
			Vec3 mobAt = Vec3.atBottomCenterOf(start.east(3).south(6));
			husk.snapTo(mobAt.x, mobAt.y, mobAt.z);
			husk.setNoAi(true);
			husk.setPersistenceRequired();
			level.addFreshEntity(husk);
			return new Scene(start, wolf, husk);
		});
	}

	private static void protectWolf(ClientGameTestContext context, TestSingleplayerContext world, Scene scene) {
		stand(context, world, scene.start());
		Vec3 aim = Vec3.atBottomCenterOf(scene.start().south(3)).add(0, .5, 0);
		context.runOnClient(mc -> mc.player.lookAt(EntityAnchorArgument.Anchor.EYES, aim));
		context.waitFor(mc -> mc.player.getItemBySlot(EquipmentSlot.CHEST).is(VeldarItems.IRON_HEART)
			&& mc.hitResult instanceof EntityHitResult hit && hit.getEntity() instanceof Wolf, 60);
		pressAndExpect(context, world, VeldarKeys.THIRD, "surety");
		int combatStart = world.getServer().computeOnServer(server -> {
			CombatClock.start(world.getConnection().getServerPlayer());
			return server.getTickCount();
		});
		world.getServer().waitFor(server -> server.getTickCount() >= combatStart + 10);
		world.getServer().runOnServer(server -> CombatClock.clear(world.getConnection().getServerPlayer()));
		context.waitTicks(10);
		shot(context, "stage8b_surety_for_wolf");
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			Wolf wolf = scene.wolf();
			wolf.setHealth(2);
			wolf.hurtServer(player.level(), player.damageSources().mobAttack(scene.husk()), 6);
			check(wolf.isAlive() && wolf.getHealth() == 4, "the H pledge still saves the wolf after combat hours end");
		});
	}

	private static void lightCandle(ClientGameTestContext context, TestSingleplayerContext world, Scene scene) {
		BlockPos death = scene.start().south(7);
		stand(context, world, death);
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			player.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
			player.getInventory().setItem(12, new ItemStack(Items.APPLE));
			player.setHealth(1);
			player.hurtServer(player.level(), player.damageSources().mobAttack(scene.husk()), 1000);
		});
		context.waitFor(mc -> mc.gui.screen() instanceof DeathScreen, 60);
		context.runOnClient(mc -> mc.player.respawn());
		context.waitFor(mc -> mc.gui.screen() == null && mc.player.isAlive(), 100);
		BlockPos lower = world.getServer().computeOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			var grave = GravesApi.getLastGraveOf(player).orElseThrow();
			check(!grave.isEmpty(), "a mob kill placed a nonempty obelisk");
			give(world, VeldarItems.NIGHT_HAG, "night_hag", EquipmentSlot.HEAD);
			ManaService.fill(player);
			return grave.getLocation().blockPos();
		});
		stand(context, world, lower.north(5));
		context.waitFor(mc -> mc.level.getBlockState(lower).is(GravesRegistry.GRAVE_BLOCK)
			&& mc.player.getItemBySlot(EquipmentSlot.HEAD).is(VeldarItems.NIGHT_HAG), 80);
		context.getInput().lookAt(lower.above());
		var thread = Veldar.id("candle_thread");
		context.waitFor(mc -> ClientSigns.get().stream().anyMatch(sign -> sign.sign().id().equals(thread)), 60);
		pressAndExpect(context, world, VeldarKeys.THIRD, "candle");
		context.waitFor(mc -> ClientSigns.get().stream().anyMatch(sign -> sign.sign().id().equals(Veldar.id("candle"))), 60);
		context.waitFor(mc -> ClientSigns.get().stream().noneMatch(sign -> sign.sign().id().equals(thread)), 60);
		BlockPos view = lower.north(12).above(6);
		world.getServer().runOnServer(server -> world.getConnection().getServerPlayer().level()
			.setBlockAndUpdate(view.below(), Blocks.POLISHED_DEEPSLATE.defaultBlockState()));
		stand(context, world, view);
		context.getInput().lookAt(lower);
		context.waitTicks(10);
		shot(context, "stage8b_candle_at_pve_obelisk");
		world.getServer().runOnServer(server -> server.getWorldData().overworldData().setGameTime(server.overworld().getGameTime() + 3601));
		context.waitFor(mc -> ClientSigns.get().stream().noneMatch(sign -> sign.sign().id().equals(Veldar.id("candle"))), 40);
		world.getServer().runOnServer(server -> ManaService.fill(world.getConnection().getServerPlayer()));
		var remote = pressPower(context, world, VeldarKeys.THIRD);
		check(remote.outcome(Veldar.id("candle")).orElseThrow() == dev.veldar.power.DispatchReport.Outcome.REFUSED,
			"the finished remote thread cannot light another circle once the first expires");
		stand(context, world, lower.north(5));
		pressAndExpect(context, world, VeldarKeys.THIRD, "candle");
		context.waitFor(mc -> ClientSigns.get().stream().anyMatch(sign -> sign.sign().id().equals(Veldar.id("candle"))), 60);
		world.getServer().runOnServer(server -> GravesApi.getLastGraveOf(world.getConnection().getServerPlayer())
			.orElseThrow().setState(GraveState.MEMORIAL, 0));
		context.waitFor(mc -> ClientSigns.get().stream().noneMatch(sign -> sign.sign().id().equals(Veldar.id("candle"))), 40);
	}
}
