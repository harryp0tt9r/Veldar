package dev.veldar.test;

import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicInteger;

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
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;

import dev.veldar.Veldar;
import dev.veldar.client.ClientAdder;
import dev.veldar.client.ClientBindweed;
import dev.veldar.client.ClientSigns;
import dev.veldar.client.VeldarKeys;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.ManaStats;
import dev.veldar.mana.reserve.ReserveSources;
import dev.veldar.master.MasterService;
import dev.veldar.master.Masters;
import dev.veldar.serpent.Bindweed;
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
				// Make the bend a route cell so pausing there gives the server a position to sample.
				boolean corridor = (x == 0 && z >= 0 && z < 6) || (z == 6 && x >= 0 && x < 8);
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
		context.waitTicks(45);
		AtomicInteger notices = new AtomicInteger();
		ClientReceiveMessageEvents.GAME.register((message, overlay) -> notices.incrementAndGet());
		context.getInput().pressKey(VeldarKeys.ABILITY);
		context.waitFor(mc -> hasSign(SignIds.BINDWEED) && ClientBindweed.revealed(1) >= 2, 100);
		long first = context.computeOnClient(mc -> mc.level.getGameTime());
		double initial = context.computeOnClient(mc -> ClientBindweed.revealed(1));
		if (initial >= 3) throw new AssertionError("the route must start with the two near sparks");
		shotAt(context, "bindweed_wave_start", first);
		context.waitFor(mc -> mc.level.getGameTime() >= first + 12 && ClientBindweed.revealed(1) > initial, 30);
		shotAt(context, "bindweed_wave_early", first);
		context.waitFor(mc -> ClientBindweed.revealed(1) >= 7.99, 60);
		shotAt(context, "bindweed_wave_complete", first);

		context.getInput().holdKey(options -> options.keyUp);
		try {
			context.waitFor(mc -> mc.player.getZ() >= bend.getZ() + 0.35, 45);
		} finally {
			context.getInput().releaseKey(options -> options.keyUp);
		}
		context.getInput().lookAt(ore.below());
		context.waitFor(mc -> ClientBindweed.revealed(1) > 8, 30);
		shotAt(context, "bindweed_wave_after_turn", first);
		context.getInput().holdKey(options -> options.keyUp);
		try {
			context.waitFor(mc -> ClientSigns.get().stream().anyMatch(entry -> entry.sign().id().equals(SignIds.BINDWEED_WALL)
				&& entry.sign().number() == 2) && ClientBindweed.hasArrivalMarker(), 75);
		} finally {
			context.getInput().releaseKey(options -> options.keyUp);
		}
		shotAt(context, "bindweed_sealed_wall", first);
		context.getInput().holdKey(options -> options.keyDown);
		try {
			context.waitTicks(8);
		} finally {
			context.getInput().releaseKey(options -> options.keyDown);
		}
		context.waitTicks(2);
		shotAt(context, "bindweed_wall_pointer", first);
		context.runOnClient(mc -> {
			if (!ClientBindweed.hasArrivalMarker() || ClientBindweed.revealed(1) >= 0) {
				throw new AssertionError("the road clears while the stable wall marker remains");
			}
		});
		BlockPos wall = ore.west(2);
		BlockPos nextWall = wall.east();
		long spent = singleplayer.getServer().computeOnServer(server -> {
			var player = singleplayer.getConnection().getServerPlayer();
			return ManaStats.spentBy(player.getUUID()).getOrDefault(Bindweed.POWER, 0L);
		});
		context.waitTicks(45);
		context.runOnClient(mc -> {
			if (!ClientBindweed.hasArrivalMarker(wall, true)) throw new AssertionError("the wall marker expired before digging");
		});
		removeBlock(singleplayer, wall);
		context.waitFor(mc -> ClientBindweed.hasArrivalMarker(nextWall, true) && !ClientBindweed.hasArrivalMarker(wall, true), 20);
		shotAt(context, "bindweed_next_wall", first);
		removeBlock(singleplayer, wall.below());
		context.waitTicks(3);
		context.runOnClient(mc -> {
			if (!ClientBindweed.hasArrivalMarker(nextWall, true)) throw new AssertionError("an unrelated break moved the marker");
		});
		removeBlock(singleplayer, nextWall);
		context.waitFor(mc -> ClientBindweed.hasArrivalMarker(ore, false) && !ClientBindweed.hasArrivalMarker(nextWall, true), 20);
		shotAt(context, "bindweed_mined_to_ore", first);
		removeBlock(singleplayer, ore);
		context.waitFor(mc -> !ClientBindweed.hasArrivalMarker(), 20);
		singleplayer.getServer().runOnServer(server -> {
			var player = singleplayer.getConnection().getServerPlayer();
			if (Bindweed.active(player) || ManaStats.spentBy(player.getUUID()).getOrDefault(Bindweed.POWER, 0L) != spent) {
				throw new AssertionError("digging on the marker restarted or charged the road");
			}
		});
		if (notices.get() != 0) throw new AssertionError("Bindweed emitted automatic chat or action bar text");
	}

	private static void removeBlock(TestSingleplayerContext singleplayer, BlockPos block) {
		singleplayer.getServer().runOnServer(server ->
			singleplayer.getConnection().getServerPlayer().level().setBlockAndUpdate(block, Blocks.AIR.defaultBlockState()));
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
			&& pose.head().x < origin.getX() + 7.75 && pose.head().z > origin.getZ() + 4), 50);
		shotAt(context, "adder_around_wall", first);
		context.waitFor(mc -> {
			var near = ClientAdder.poses(0.25F);
			var far = ClientAdder.poses(0.75F);
			if (near.isEmpty() || far.isEmpty()) return false;
			double distance = near.getFirst().head().distanceTo(far.getFirst().head());
			return distance > 0.01 && distance <= 0.30;
		}, 12);

		context.getInput().lookAt(origin.offset(8, 0, 3));
		context.waitFor(mc -> {
			var poses = ClientAdder.poses(1);
			if (poses.isEmpty()) return false;
			var visible = poses.getFirst();
			var previous = ClientAdder.poses(0).getFirst();
			for (int frame = 1; frame <= 20; frame++) {
				var next = ClientAdder.poses(frame / 20F).getFirst();
				for (int joint = 0; joint < next.body().size(); joint++) {
					if (previous.body().get(joint).distanceTo(next.body().get(joint)) > 0.07) {
						throw new AssertionError("a snake joint jumped between adjacent frames near the step");
					}
				}
				previous = next;
			}
			return visible.head().y > origin.getY() + 0.6 && visible.body().getLast().y < origin.getY() + 0.7;
		}, 35);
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

	private static void shotAt(ClientGameTestContext context, String name, long first) {
		long elapsed = (context.computeOnClient(mc -> mc.level.getGameTime()) - first) * 50;
		shot(context, name + "_" + elapsed + "ms");
	}

	private static void shot(ClientGameTestContext context, String name) {
		if (!Files.isRegularFile(context.takeScreenshot(name))) throw new AssertionError("missing screenshot " + name);
	}
}
