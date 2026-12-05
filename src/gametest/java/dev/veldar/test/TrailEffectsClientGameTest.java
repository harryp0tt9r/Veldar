package dev.veldar.test;

import java.nio.file.Files;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LightBlock;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

import dev.veldar.Veldar;
import dev.veldar.client.ClientSigns;
import dev.veldar.client.VeldarKeys;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.ManaService;
import dev.veldar.master.MasterService;
import dev.veldar.master.Masters;
import dev.veldar.sign.SignIds;

@SuppressWarnings("UnstableApiUsage")
public final class TrailEffectsClientGameTest implements FabricClientGameTest {
	@Override
	public void runTest(ClientGameTestContext context) {
		try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
			singleplayer.getConnection().waitForChunksRender();
			BlockPos origin = singleplayer.getServer().computeOnServer(server -> {
				server.setDifficulty(Difficulty.NORMAL, true);
				ServerPlayer player = singleplayer.getConnection().getServerPlayer();
				player.setGameMode(GameType.SURVIVAL);
				return player.blockPosition().above(30);
			});
			bindweed(context, singleplayer, origin);
			adder(context, singleplayer, origin.above(12));
		}
	}

	private static void bindweed(ClientGameTestContext context, TestSingleplayerContext singleplayer, BlockPos origin) {
		BlockPos bend = origin.south(6);
		BlockPos ore = bend.east(8).above();
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			for (BlockPos cell : BlockPos.betweenClosed(origin.offset(-1, -1, -1), origin.offset(8, 3, 7))) {
				int x = cell.getX() - origin.getX();
				int y = cell.getY() - origin.getY();
				int z = cell.getZ() - origin.getZ();
				boolean corridor = (x == 0 && z >= 0 && z < 6) || (z == 6 && x >= 0 && x < 8) || (x == 1 && z == 5);
				var block = corridor && y >= 0 && y <= 1 ? Blocks.AIR.defaultBlockState() : Blocks.DEEPSLATE.defaultBlockState();
				if (corridor && y == 2 && (x == 0 && (z == 0 || z == 5) || z == 6 && (x == 3 || x == 7))) {
					block = Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 7);
				}
				if (cell.equals(ore)) block = Blocks.DEEPSLATE_IRON_ORE.defaultBlockState();
				player.level().setBlockAndUpdate(cell, block);
			}
			equip(player, "great_serpent");
			teleport(player, bend.north(2));
		});
		singleplayer.getConnection().waitForChunksRender();
		context.waitFor(mc -> mc.player.getMainHandItem().is(VeldarItems.GREAT_SERPENT)
			&& mc.player.blockPosition().equals(bend.north(2)), 40);
		context.getInput().lookAt(bend.east(1));
		context.getInput().pressKey(VeldarKeys.ABILITY);
		context.waitFor(mc -> hasSign(SignIds.BINDWEED) && particleCount(mc.particleEngine.countParticles()) >= 8, 40);
		shot(context, "bindweed_039_cave_turn");

		// Once around the bend, the same route should point east down the other leg.
		move(context, singleplayer, bend.east(1));
		context.getInput().lookAt(ore.below());
		context.runOnClient(mc -> mc.particleEngine.clearParticles());
		context.waitFor(mc -> particleCount(mc.particleEngine.countParticles()) >= 8, 30);
		shot(context, "bindweed_039_cave_after_turn");

		move(context, singleplayer, bend.east(5));
		context.getInput().lookAt(ore);
		context.waitFor(mc -> hasSign(SignIds.BINDWEED_ARRIVED) && particleCount(mc.particleEngine.countParticles()) >= 8, 40);
		shot(context, "bindweed_039_cave_vein");
	}

	private static void adder(ClientGameTestContext context, TestSingleplayerContext singleplayer, BlockPos origin) {
		BlockPos impact = origin.south(3).below();
		BlockPos target = origin.offset(8, 0, 3);
		int targetId = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set noon");
			ManaService.warm(player);
			for (BlockPos cell : BlockPos.betweenClosed(origin.offset(-2, -1, -2), origin.offset(12, -1, 7))) {
				player.level().setBlockAndUpdate(cell, Blocks.POLISHED_DEEPSLATE.defaultBlockState());
			}
			equip(player, "snake_tongue");
			player.getInventory().setItem(1, new ItemStack(Items.ARROW, 16));
			teleport(player, origin);
			var husk = EntityTypes.HUSK.create(player.level(), EntitySpawnReason.COMMAND);
			if (husk == null) throw new AssertionError("the adder scene needs a husk");
			Vec3 at = Vec3.atBottomCenterOf(target);
			husk.snapTo(at.x, at.y, at.z, 170F, 0F);
			husk.setNoAi(true);
			husk.setPersistenceRequired();
			player.level().addFreshEntity(husk);
			return husk.getId();
		});
		singleplayer.getConnection().waitForChunksRender();
		context.waitFor(mc -> mc.player.getMainHandItem().is(VeldarItems.SNAKE_TONGUE)
			&& mc.player.blockPosition().equals(origin) && mc.level.getEntity(targetId) != null, 40);
		context.getInput().lookAt(impact);
		context.getInput().pressKey(VeldarKeys.ABILITY);
		context.waitFor(mc -> hasSign(SignIds.ADDER), 40);
		context.getInput().holdKey(options -> options.keyUse);
		context.waitFor(mc -> mc.player.isUsingItem() && mc.player.getTicksUsingItem() >= 22, 50);
		shot(context, "adder_039_charge");
		context.runOnClient(mc -> mc.particleEngine.clearParticles());
		context.getInput().releaseKey(options -> options.keyUse);
		context.waitFor(mc -> !hasSign(SignIds.ADDER), 20);
		context.getInput().lookAt(origin.offset(3, 0, 3));
		context.waitFor(mc -> particleCount(mc.particleEngine.countParticles()) >= 16, 40);
		context.waitTicks(4);
		shot(context, "adder_039_movement");

		context.getInput().lookAt(target.above());
		context.waitFor(mc -> mc.level.getEntity(targetId) instanceof LivingEntity mob && mob.hurtTime > 0, 40);
		context.waitTick();
		shot(context, "adder_039_bite");
	}

	private static void equip(ServerPlayer player, String id) {
		ItemStack master = MasterService.reissue(player.level().getServer(), Masters.byId(Veldar.id(id)).orElseThrow(), player.nameAndId(), 2).stack();
		player.getInventory().setSelectedSlot(0);
		player.getInventory().setItem(0, master);
		ManaService.fill(player);
	}

	private static void move(ClientGameTestContext context, TestSingleplayerContext singleplayer, BlockPos cell) {
		singleplayer.getServer().runOnServer(server -> teleport(singleplayer.getConnection().getServerPlayer(), cell));
		context.waitFor(mc -> mc.player.blockPosition().equals(cell), 40);
	}

	private static void teleport(ServerPlayer player, BlockPos cell) {
		Vec3 at = Vec3.atBottomCenterOf(cell);
		player.teleportTo(at.x, at.y, at.z);
	}

	private static boolean hasSign(Identifier id) {
		return ClientSigns.get().stream().anyMatch(entry -> entry.sign().id().equals(id));
	}

	private static int particleCount(String debug) {
		return Integer.parseInt(debug.substring(debug.indexOf("T ") + 2).trim());
	}

	private static void shot(ClientGameTestContext context, String name) {
		if (!Files.isRegularFile(context.takeScreenshot(name))) throw new AssertionError("missing screenshot " + name);
	}
}
