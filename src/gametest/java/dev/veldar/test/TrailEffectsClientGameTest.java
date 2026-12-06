package dev.veldar.test;

import java.nio.file.Files;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LightBlock;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

import dev.veldar.Veldar;
import dev.veldar.client.ClientAdder;
import dev.veldar.client.ClientSigns;
import dev.veldar.client.VeldarKeys;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.reserve.ReserveSources;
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
			context.waitTicks(60);
			adder(context, singleplayer, origin.above(12));
		}
	}

	private static void bindweed(ClientGameTestContext context, TestSingleplayerContext singleplayer, BlockPos origin) {
		BlockPos bend = origin.south(6);
		BlockPos ore = bend.east(10).above();
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			for (BlockPos cell : BlockPos.betweenClosed(origin.offset(-1, -1, -1), origin.offset(11, 3, 7))) {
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
		context.getInput().lookAt(bend);
		context.runOnClient(mc -> mc.particleEngine.clearParticles());
		context.getInput().pressKey(VeldarKeys.ABILITY);
		context.waitFor(mc -> hasSign(SignIds.BINDWEED) && particles(mc) >= 1, 100);
		long first = context.computeOnClient(mc -> mc.level.getGameTime());
		int initial = context.computeOnClient(TrailEffectsClientGameTest::particles);
		shotAt(context, "bindweed_wave_start", first);
		context.waitFor(mc -> mc.level.getGameTime() >= first + 12, 30);
		shotAt(context, "bindweed_wave_early", first);
		move(context, singleplayer, bend.east(1));
		context.getInput().lookAt(ore.below());
		context.waitFor(mc -> mc.level.getGameTime() >= first + 29, 45);
		shotAt(context, "bindweed_wave_after_turn", first);
		context.waitFor(mc -> mc.level.getGameTime() >= first + 50 && particles(mc) > initial, 45);
		shotAt(context, "bindweed_wave_complete", first);

		move(context, singleplayer, bend.east(7));
		context.getInput().lookAt(ore);
		context.waitFor(mc -> ClientSigns.get().stream().anyMatch(entry -> entry.sign().id().equals(SignIds.BINDWEED_WALL)
			&& entry.sign().number() == 2) && particles(mc) >= 8, 40);
		shotAt(context, "bindweed_sealed_wall", first);
	}

	private static void adder(ClientGameTestContext context, TestSingleplayerContext singleplayer, BlockPos origin) {
		BlockPos impact = origin.south(3).below();
		BlockPos target = origin.offset(12, 1, 3);
		BlockPos viewpoint = origin.offset(7, 1, 6);
		int targetId = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set noon");
			ManaService.warm(player);
			ReserveSources.awardAnchor(player);
			for (BlockPos cell : BlockPos.betweenClosed(origin.offset(-2, -1, -2), origin.offset(14, -1, 4))) {
				player.level().setBlockAndUpdate(cell, Blocks.POLISHED_DEEPSLATE.defaultBlockState());
			}
			for (BlockPos cell : BlockPos.betweenClosed(origin.offset(3, 0, -2), origin.offset(3, 1, 3))) {
				player.level().setBlockAndUpdate(cell, Blocks.POLISHED_DEEPSLATE.defaultBlockState());
			}
			for (BlockPos cell : BlockPos.betweenClosed(origin.offset(8, 0, -2), origin.offset(14, 0, 4))) {
				player.level().setBlockAndUpdate(cell, Blocks.SMOOTH_STONE.defaultBlockState());
			}
			player.level().setBlockAndUpdate(viewpoint.below(), Blocks.SMOOTH_STONE.defaultBlockState());
			equip(player, "snake_tongue");
			player.getInventory().setItem(1, new ItemStack(Items.ARROW, 16));
			teleport(player, origin);
			var husk = EntityTypes.HUSK.create(player.level(), EntitySpawnReason.COMMAND);
			if (husk == null) throw new AssertionError("the adder scene needs a husk");
			Vec3 at = Vec3.atBottomCenterOf(target);
			husk.snapTo(at.x, at.y, at.z, 170F, 0F);
			husk.setNoAi(true);
			husk.setPersistenceRequired();
			husk.getAttribute(Attributes.MAX_HEALTH).setBaseValue(100);
			husk.setHealth(100);
			player.level().addFreshEntity(husk);
			return husk.getId();
		});
		singleplayer.getConnection().waitForChunksRender();
		context.waitFor(mc -> mc.player.getMainHandItem().is(VeldarItems.SNAKE_TONGUE)
			&& mc.player.blockPosition().equals(origin) && mc.level.getEntity(targetId) != null, 40);
		shoot(context, impact);
		context.waitFor(mc -> !ClientAdder.poses(1).isEmpty(), 40);
		long first = context.computeOnClient(mc -> mc.level.getGameTime());
		shotAt(context, "adder_emerges_from_arrow", first);

		move(context, singleplayer, viewpoint);
		context.getInput().lookAt(origin.offset(5, 0, 4));
		context.waitFor(mc -> ClientAdder.poses(1).stream().anyMatch(pose -> pose.head().x >= origin.getX() + 3.25
			&& pose.head().x < origin.getX() + 7.75 && pose.head().z > origin.getZ() + 4), 35);
		shotAt(context, "adder_around_wall", first);
		context.waitFor(mc -> {
			var near = ClientAdder.poses(0.25F);
			var far = ClientAdder.poses(0.75F);
			if (near.isEmpty() || far.isEmpty()) return false;
			double distance = near.getFirst().head().distanceTo(far.getFirst().head());
			return distance > 0.01 && distance <= 0.30;
		}, 12);

		context.getInput().lookAt(origin.offset(8, 0, 3));
		context.waitFor(mc -> ClientAdder.poses(1).stream().anyMatch(pose -> pose.head().y > origin.getY() + 0.6
			&& pose.body().getLast().y < origin.getY() + 0.7), 35);
		shotAt(context, "adder_climbs_with_tail_below", first);

		context.getInput().lookAt(target);
		context.waitFor(mc -> mc.level.getEntity(targetId) instanceof LivingEntity mob && mob.hurtTime > 0
			&& ClientAdder.poses(1).stream().anyMatch(ClientAdder.Pose::striking), 40);
		shot(context, "adder_strike");
		context.waitTick();
		shot(context, "adder_bite_rings");
		context.waitFor(mc -> ClientAdder.poses(1).isEmpty(), 30);
		shotAt(context, "adder_gone_after_bite", first);

		context.waitFor(mc -> mc.level.getGameTime() >= first + 210, 230);
		singleplayer.getServer().runOnServer(server -> ManaService.fill(singleplayer.getConnection().getServerPlayer()));
		move(context, singleplayer, origin);
		shoot(context, impact);
		context.waitFor(mc -> !ClientAdder.poses(1).isEmpty(), 40);
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			var nether = server.getLevel(Level.NETHER);
			if (nether == null) throw new AssertionError("the world change needs the Nether");
			player.teleport(new TeleportTransition(nether, new Vec3(0.5, 120, 0.5), Vec3.ZERO,
				player.getYRot(), player.getXRot(), TeleportTransition.DO_NOTHING));
		});
		context.waitFor(mc -> mc.level != null && mc.level.dimension().equals(Level.NETHER), 150);
		context.runOnClient(mc -> {
			if (!ClientAdder.poses(1).isEmpty()) throw new AssertionError("a crawler survived a world change on the client");
		});
		shot(context, "adder_gone_after_world_change");
	}

	private static void shoot(ClientGameTestContext context, BlockPos impact) {
		context.getInput().lookAt(impact);
		context.getInput().pressKey(VeldarKeys.ABILITY);
		context.waitFor(mc -> hasSign(SignIds.ADDER), 40);
		context.getInput().holdKey(options -> options.keyUse);
		context.waitFor(mc -> mc.player.isUsingItem() && mc.player.getTicksUsingItem() >= 22, 50);
		context.getInput().releaseKey(options -> options.keyUse);
		context.waitFor(mc -> !hasSign(SignIds.ADDER), 20);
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

	private static int particles(Minecraft client) {
		String debug = client.particleEngine.countParticles();
		return Integer.parseInt(debug.substring(debug.indexOf("T ") + 2).trim());
	}

	private static void shotAt(ClientGameTestContext context, String name, long first) {
		long elapsed = (context.computeOnClient(mc -> mc.level.getGameTime()) - first) * 50;
		shot(context, name + "_" + elapsed + "ms");
	}

	private static void shot(ClientGameTestContext context, String name) {
		if (!Files.isRegularFile(context.takeScreenshot(name))) throw new AssertionError("missing screenshot " + name);
	}
}
