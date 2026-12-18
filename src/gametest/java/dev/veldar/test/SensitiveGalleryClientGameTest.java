package dev.veldar.test;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import dev.veldar.fx.VeldarSound;
import dev.veldar.sensitive.CrawlerPose;
import net.minecraft.client.sounds.SoundEventListener;

import com.mojang.blaze3d.platform.InputConstants;
import dev.veldar.sensitive.SensitiveKind;
import dev.veldar.sensitive.SensitiveMob;
import dev.veldar.sensitive.SensitivePulses;
import dev.veldar.sensitive.SensitiveRenderer;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

@SuppressWarnings("UnstableApiUsage")
public final class SensitiveGalleryClientGameTest implements FabricClientGameTest {
	@Override
	public void runTest(ClientGameTestContext context) {
		try (var world = context.worldBuilder().create()) {
			world.getConnection().waitForChunksRender();
			List<SensitiveMob> row = new ArrayList<>();
			var base = world.getServer().computeOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				player.setGameMode(GameType.SPECTATOR);
				var source = server.createCommandSourceStack().withSuppressedOutput();
				server.getCommands().performPrefixedCommand(source, "time set 6000");
				server.getCommands().performPrefixedCommand(source, "weather clear");
				var origin = player.blockPosition().above(26);
				var level = player.level();
				for (var pos : BlockPos.betweenClosed(origin.offset(-12, -1, -4), origin.offset(29, -1, 12))) {
					level.setBlockAndUpdate(pos, Blocks.CONCRETE.gray().defaultBlockState());
				}
				for (var pos : BlockPos.betweenClosed(origin.offset(-12, 0, -4), origin.offset(29, 8, -4))) {
					level.setBlockAndUpdate(pos, Blocks.CONCRETE.lightGray().defaultBlockState());
				}
				stage(level, origin, row);
				return origin;
			});
			int fov = context.computeOnClient(mc -> mc.options.fov().get());
			context.runOnClient(mc -> mc.options.fov().set(35));
			context.getInput().pressKey(InputConstants.KEY_F1);
			try {
				camera(context, world, base.east(18), 0, 10.5, 2.15);
				shot(context, "sensitive_gate");
				for (int variant = 0; variant < 3; variant++) crawler(context, world, base.east(26), variant);
				for (int stage = 0; stage <= 2; stage++) {
					int variant = stage;
					String prefix = List.of("sensitive_", "tainted_", "warped_").get(stage);
					if (stage != 0) {
						world.getServer().runOnServer(server -> {
							server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), "time set 6000");
							row.forEach(SensitiveMob::discard);
							row.clear();
							lineup(world.getConnection().getServerPlayer().level(), base, row, variant);
						});
						context.waitTicks(20);
					}
					camera(context, world, base.west(4), .9, 3.75, 1.0);
					shot(context, prefix + "faceless");
					world.getServer().runOnServer(server -> {
						row.get(0).swingForAttack(InteractionHand.MAIN_HAND);
						row.get(1).swingForAttack(InteractionHand.MAIN_HAND);
					});
					context.waitFor(mc -> mc.level.getEntity(row.get(0).getId()) instanceof SensitiveMob smith
						&& mc.level.getEntity(row.get(1).getId()) instanceof SensitiveMob trader
						&& smith.getSwingAnimation(1) >= .2f && trader.getSwingAnimation(1) >= .2f, 20);
					shot(context, prefix + "faceless_strike");
					camera(context, world, base, 0, 9.6, 1.4);
					shot(context, prefix + "day");
					world.getServer().runOnServer(server -> {
						var player = world.getConnection().getServerPlayer();
						row.forEach(mob -> mob.setNoAi(false));
						SensitivePulses.emit(player.level(), Vec3.atBottomCenterOf(base.south(8)), player.getUUID(), true);
					});
					context.waitTicks(11);
					world.getServer().runOnServer(server -> row.forEach(mob -> mob.setNoAi(true)));
					context.waitTicks(4);
					shot(context, prefix + "reaction");
					world.getServer().runOnServer(server -> server.getCommands().performPrefixedCommand(
						server.createCommandSourceStack().withSuppressedOutput(), "time set 18000"));
					context.waitTicks(30);
					shot(context, prefix + "night");
				}
			} finally {
				context.getInput().pressKey(InputConstants.KEY_F1);
				context.runOnClient(mc -> mc.options.fov().set(fov));
			}
		}
	}

	private static void crawler(ClientGameTestContext context, TestSingleplayerContext world, BlockPos pos, int stage) {
		String prefix = "crawler_" + stage + "_";
		var mob = world.getServer().computeOnServer(server -> {
			var level = world.getConnection().getServerPlayer().level();
			var crawler = stand(level, pos.above(4), SensitiveKind.CRAWLER, 1, stage);
			crawler.setNoGravity(true);
			return crawler;
		});
		int id = mob.getId();
		camera(context, world, pos.above(4), .3, .7, .4, -2.6);
		shot(context, prefix + "below");
		camera(context, world, pos.above(4), .3, .7, .4, 2.6);
		shot(context, prefix + "above");
		world.getServer().runOnServer(server -> {
			mob.setNoGravity(false);
			mob.snapTo(Vec3.atBottomCenterOf(pos), 0, 0);
		});
		camera(context, world, pos, 2.7, .2, .43);
		shot(context, prefix + "side");
		camera(context, world, pos, 1.3, 2.45, .45);
		shot(context, prefix + "closed");
		context.runOnClient(mc -> CrawlerPose.checkWalk(mc, (SensitiveMob) mc.level.getEntity(id)));
		var closed = context.computeOnClient(mc -> CrawlerPose.read(mc, (SensitiveMob) mc.level.getEntity(id)));
		var heard = new AtomicInteger();
		SoundEventListener listener = (sound, data, range) -> {
			if (VeldarSound.CRAWLER_OPEN.id().equals(sound.getIdentifier())) heard.incrementAndGet();
		};
		context.runOnClient(mc -> mc.getSoundManager().addListener(listener));
		try {
			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				mob.setNoAi(false);
				SensitivePulses.emit(player.level(), Vec3.atBottomCenterOf(pos.south(4)), player.getUUID(), true);
			});
			context.waitFor(mc -> mc.level.getEntity(id) instanceof SensitiveMob c && c.crawlerAttackTicks() >= 2, 30);
			shot(context, prefix + "opening");
			context.waitFor(mc -> mc.level.getEntity(id) instanceof SensitiveMob c && c.crawlerAttackTicks() >= 11, 15);
			context.runOnClient(mc -> {
				var c = (SensitiveMob) mc.level.getEntity(id);
				var open = CrawlerPose.read(mc, c);
				if (heard.get() != 1 || c.crawlerAttackTicks() >= 16 || !exposed(open, closed) || open.body() <= closed.body()) {
					throw new AssertionError("warning " + heard + " at " + c.crawlerAttackTicks() + " " + closed + " -> " + open);
				}
			});
			shot(context, prefix + "open");
			aim(world, pos.south(1), -4.4, 2.3, 1.1, .45);
			context.waitFor(mc -> mc.level.getEntity(id) instanceof SensitiveMob c && c.getY() > pos.getY() + .42
				&& c.getZ() > pos.getZ() + .95 && c.crawlerAttackTicks() >= 19
				&& CrawlerPose.read(mc, c).body() < closed.body() && !exposed(CrawlerPose.read(mc, c), closed), 20);
			shot(context, prefix + "jump");
			aim(world, pos.south(3), -4, 1.6, .65, .55);
			context.waitFor(mc -> mc.level.getEntity(id) instanceof SensitiveMob c && c.onGround()
				&& c.crawlerRecoveryTicks() > 0 && !c.crawlerStunned(), 25);
			shot(context, prefix + "landing");
			aim(world, pos.south(4), -1.4, 2.6, .45, .9);
			context.waitTicks(6);
			context.runOnClient(mc -> {
				var c = (SensitiveMob) mc.level.getEntity(id);
				if (c.crawlerRecoveryTicks() == 0 || !exposed(CrawlerPose.read(mc, c), closed))
					throw new AssertionError("miss did not expose the core");
			});
			shot(context, prefix + "miss");
			context.waitFor(mc -> mc.level.getEntity(id) instanceof SensitiveMob c
				&& c.crawlerAttackTicks() == 0 && c.crawlerRecoveryTicks() == 0, 45);
			context.runOnClient(mc -> {
				var rest = CrawlerPose.read(mc, (SensitiveMob) mc.level.getEntity(id));
				if (Math.abs(rest.left() - closed.left()) + Math.abs(rest.right() - closed.right()) > .05f)
					throw new AssertionError("shell did not close " + rest);
			});
			interruptCrawler(context, world, mob, pos, prefix, closed);
			if (stage == 0) checkPursuit(context, world, mob, pos, closed, heard);
		} finally {
			context.runOnClient(mc -> mc.getSoundManager().removeListener(listener));
			world.getServer().runOnServer(server -> mob.discard());
		}
	}

	private static void interruptCrawler(ClientGameTestContext context, TestSingleplayerContext world,
			SensitiveMob mob, BlockPos pos, String prefix, CrawlerPose closed) {
		int id = mob.getId();
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			player.setGameMode(GameType.SURVIVAL);
			player.teleportTo(pos.getX() + .5, pos.getY(), pos.getZ() + 2.65);
			mob.snapTo(Vec3.atBottomCenterOf(pos), 0, 0);
			mob.setDeltaMovement(Vec3.ZERO);
			mob.setNoAi(false);
			SensitivePulses.committed(player, player.level(), player.position(), 3);
		});
		context.waitFor(mc -> mc.level.getEntity(id) instanceof SensitiveMob c && c.crawlerAttackTicks() >= 8, 25);
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			player.lookAt(EntityAnchorArgument.Anchor.EYES, mob.position().add(0, .68, 0));
			player.attack(mob);
			player.setGameMode(GameType.SPECTATOR);
		});
		context.waitFor(mc -> mc.level.getEntity(id) instanceof SensitiveMob c && c.crawlerStunned(), 10);
		aim(world, pos, 1.2, 2.8, .46, .8);
		context.waitTicks(11);
		context.runOnClient(mc -> {
			var c = (SensitiveMob) mc.level.getEntity(id);
			if (!c.crawlerStunned() || !c.onGround() || c.getZ() > pos.getZ() + .75
					|| !exposed(CrawlerPose.read(mc, c), closed)) throw new AssertionError("strike failed to stop leap");
		});
		shot(context, prefix + "interrupted");
	}

	// Retaliation from an ordinary melee hit, with no new power cast or forced target.
	private static void checkPursuit(ClientGameTestContext context, TestSingleplayerContext world,
			SensitiveMob mob, BlockPos pos, CrawlerPose closed, AtomicInteger heard) {
		int id = mob.getId();
		context.waitFor(mc -> mc.level.getEntity(id) instanceof SensitiveMob c && c.crawlerRecoveryTicks() == 0, 20);
		int warnings = heard.get();
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			player.setGameMode(GameType.SURVIVAL);
			player.teleportTo(pos.getX() + .5, pos.getY(), pos.getZ() + 2.5);
			player.lookAt(EntityAnchorArgument.Anchor.EYES, mob.position().add(0, .4, 0));
			player.attack(mob);
			player.teleportTo(pos.getX() + .5, pos.getY(), pos.getZ() + 6.5);
			player.lookAt(EntityAnchorArgument.Anchor.EYES, mob.position().add(0, .5, 0));
		});
		context.waitFor(mc -> mc.level.getEntity(id) instanceof SensitiveMob c && c.crawlerAttackTicks() >= 9, 90);
		context.runOnClient(mc -> {
			var c = (SensitiveMob) mc.level.getEntity(id);
			if (heard.get() != warnings + 1 || c.crawlerAttackTicks() >= 16 || !exposed(CrawlerPose.read(mc, c), closed))
				throw new AssertionError("missing pursuit warning or exposed core");
		});
		// The melee hit can knock the Crawler back from its spawn point before takeoff.
		double launchZ = context.computeOnClient(mc -> mc.level.getEntity(id).getZ());
		shot(context, "crawler_pursuit_warning");
		context.waitFor(mc -> mc.level.getEntity(id) instanceof SensitiveMob c && !c.onGround()
			&& c.getY() > pos.getY() + .35 && c.getZ() > launchZ + 1.5, 20);
		shot(context, "crawler_pursuit_leap");
		world.getServer().runOnServer(server -> world.getConnection().getServerPlayer().setGameMode(GameType.SPECTATOR));
	}

	private static boolean exposed(CrawlerPose pose, CrawlerPose closed) {
		return pose.left() < closed.left() - .7f && pose.right() > closed.right() + .7f
			&& pose.heart() < closed.heart() - 1;
	}

	private static void lineup(ServerLevel level, BlockPos base, List<SensitiveMob> row, int variant) {
		var kinds = List.of(SensitiveKind.FACELESS, SensitiveKind.FACELESS, SensitiveKind.WATCHMAN,
			SensitiveKind.CRAWLER, SensitiveKind.FOLDER, SensitiveKind.LOST);
		for (int i = 0; i < kinds.size(); i++) {
			var mob = stand(level, base.east(i*2 - 5), kinds.get(i), 1, variant);
			mob.setTrader(i == 1);
			row.add(mob);
		}
	}

	private static void stage(ServerLevel level, BlockPos base, List<SensitiveMob> row) {
		lineup(level, base, row, 0);
		// Same player-sized mannequin in each opening. Only the second guard has a test-only scale.
		for (int h = 3; h <= 4; h++) {
			var center = base.east(h == 3 ? 15 : 20);
			for (int x = -2; x <= 3; x++) {
				for (int y = 0; y <= h; y++) {
					if (x == -2 || x == 3 || y == h) {
						level.setBlockAndUpdate(center.offset(x, y, 0), Blocks.STONE_BRICKS.defaultBlockState());
					}
				}
			}
			var player = EntityTypes.MANNEQUIN.create(level, EntitySpawnReason.COMMAND);
			player.snapTo(Vec3.atBottomCenterOf(center.west()), 0, 0);
			level.addFreshEntity(player);
			stand(level, center.east(), SensitiveKind.WATCHMAN, h == 3 ? 1 : 3.9 / 2.7, 0);
		}
	}

	private static SensitiveMob stand(ServerLevel level, BlockPos pos, SensitiveKind kind, double scale, int variant) {
		var mob = kind.type().create(level, EntitySpawnReason.COMMAND);
		UUID id = mob.getUUID();
		long roll = switch (variant) {
			case 0 -> 0;
			case 1 -> 4;
			case 2 -> 7;
			default -> throw new IllegalArgumentException();
		};
		mob.setUUID(new UUID(id.getMostSignificantBits(), (id.getLeastSignificantBits() & ~7L) | roll));
		if (SensitiveRenderer.infection(mob.getUUID()) != variant) throw new AssertionError("wrong visual variant");
		mob.snapTo(Vec3.atBottomCenterOf(pos), 0, 0);
		mob.setYHeadRot(0);
		mob.setYBodyRot(0);
		mob.getAttribute(Attributes.SCALE).setBaseValue(scale);
		mob.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0);
		mob.setNoAi(true);
		mob.setPersistenceRequired();
		level.addFreshEntity(mob);
		return mob;
	}

	private static void camera(ClientGameTestContext context, TestSingleplayerContext world, BlockPos center,
			double x, double z, double height) {
		camera(context, world, center, x, z, height, .55);
	}

	private static void camera(ClientGameTestContext context, TestSingleplayerContext world, BlockPos center,
			double x, double z, double height, double elevation) {
		aim(world, center, x, z, height, elevation);
		world.getConnection().waitForChunksRender();
		context.waitTicks(15);
	}

	private static void aim(TestSingleplayerContext world, BlockPos center, double x, double z,
			double height, double elevation) {
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			var target = Vec3.atBottomCenterOf(center).add(0, height, 0);
			var feet = target.add(x, elevation - player.getEyeHeight(), z);
			player.teleportTo(feet.x, feet.y, feet.z);
			player.lookAt(EntityAnchorArgument.Anchor.EYES, target);
		});
	}

	private static void shot(ClientGameTestContext context, String name) {
		if (!Files.isRegularFile(context.takeScreenshot(TestScreenshotOptions.of(name).withSize(1600, 900)))) {
			throw new AssertionError("missing screenshot " + name);
		}
	}
}
