package dev.veldar.sensitive;

import java.util.UUID;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

@SuppressWarnings("UnstableApiUsage")
public final class FolderClientGameTest extends SensitiveCombatScene {
	@Override
	void encounter(ClientGameTestContext context, TestSingleplayerContext world, Vec3 origin,
			String variant, int stage, int uuidRoll) {
		String prefix = "folder_" + variant + "_";
		var folder = world.getServer().computeOnServer(server -> {
			server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), "time set 6000");
			var level = world.getConnection().getServerPlayer().level();
			var mob = SensitiveKind.FOLDER.type().create(level, EntitySpawnReason.COMMAND);
			var id = mob.getUUID();
			mob.setUUID(new UUID(id.getMostSignificantBits(), (id.getLeastSignificantBits() & ~7L) | uuidRoll));
			mob.snapTo(origin, 0, 0);
			mob.setYHeadRot(0);
			mob.setYBodyRot(0);
			mob.setNoAi(true);
			mob.setPersistenceRequired();
			level.addFreshEntity(mob);
			return mob;
		});
		int id = folder.getId();
		try {
			await(context, id, prefix + "spawn", 60, (mc, mob) -> true);

			checkPose(context, id, stage, false);
			trackMob(context, id, 1.08, new Vec3(2.1, .24, 3.5));
			shot(context, prefix + "closed");
			trackMob(context, id, 1.08, new Vec3(-2.5, .55, -3.3));
			shot(context, prefix + "rear");
			context.runOnClient(mc -> mc.setCameraEntity(mc.player));
			var feet = origin.add(0, 0, 8);
			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				player.setGameMode(GameType.SURVIVAL);
				// An absolute teleport also resets the client's velocity from the preceding encounter.
				player.connection.teleport(feet.x, feet.y, feet.z, 180, 0);
				player.resetFallDistance();
				player.setInvulnerableTime(0);
				player.damageCooldownTime = 0;
				player.setHealth(player.getMaxHealth());
			});
			context.waitFor(mc -> !mc.player.isSpectator() && mc.player.onGround()
				&& mc.player.position().distanceToSqr(feet) < .0001
				&& mc.player.getDeltaMovement().horizontalDistanceSqr() < .000001, 30);
			context.waitTicks(3);

			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				folder.setNoAi(false);
				SensitivePulses.committed(player, player.level(), player.position(), 3);
			});
			await(context, id, prefix + "charge", 80, (mc, mob) -> mob.folderChargeTicks() >= 19);
			phaseShot(context, world, prefix + "charge", () -> {
				checkPose(context, id, stage, true);
				trackMob(context, id, 1.08, new Vec3(1.2, .1, 3.9));
			});
			await(context, id, prefix + "release", 30, (mc, mob) -> mob.folderChargeTicks() == 0);
			context.waitTicks(3);
			phaseShot(context, world, prefix + "flight", () -> {
				checkPose(context, id, stage, true);
				pointCamera(context, origin.add(0, 1, 2.5), new Vec3(6, 1, 3));
				context.waitTicks(6);
			});
			context.waitTicks(14);
			phaseShot(context, world, prefix + "open", () -> trackMob(context, id, 1.08, new Vec3(1.2, .1, 3.9)));
			world.getServer().runOnServer(server -> server.getCommands().performPrefixedCommand(
				server.createCommandSourceStack().withSuppressedOutput(), "time set midnight"));
			await(context, id, prefix + "repeat", 100, (mc, mob) -> mob.folderChargeTicks() >= 14);
			phaseShot(context, world, prefix + "night", () -> trackMob(context, id, 1.08, new Vec3(-1.2, .1, 3.9)));
			world.getServer().runOnServer(server -> server.getCommands().performPrefixedCommand(
				server.createCommandSourceStack().withSuppressedOutput(), "time set 6000"));
			movePlayer(world, folder, 1.6);
			await(context, id, prefix + "strike", 30, (mc, mob) -> mob.folderMeleeTicks() >= 7);
			phaseShot(context, world, prefix + "strike", () -> {
				checkPose(context, id, stage, true);
				trackMob(context, id, 1.08, new Vec3(3.2, .2, 2.6));
			});
			movePlayer(world, folder, 3.4);
			await(context, id, prefix + "backstep", 40, (mc, mob) -> mob.folderBacking() && mob.getZ() < origin.z - .4);
			phaseShot(context, world, prefix + "backstep", () -> {
				checkPose(context, id, stage, true);
				trackMob(context, id, 1.08, new Vec3(-3.5, .25, 2.2));
			});
			world.getServer().runOnServer(server -> world.getConnection().getServerPlayer().setGameMode(GameType.SPECTATOR));
			await(context, id, prefix + "closed", 80, (mc, mob) -> !mob.folderOpen());
		} finally {
			world.getServer().runOnServer(server -> {
				world.getConnection().getServerPlayer().setGameMode(GameType.SPECTATOR);
				folder.discard();
			});
		}
	}
	private static void movePlayer(TestSingleplayerContext world, SensitiveMob folder, double distance) {
		world.getServer().runOnServer(server -> world.getConnection().getServerPlayer().connection.teleport(
			folder.getX(), folder.getY(), folder.getZ() + distance, 180, 0));
	}

	private static void checkPose(ClientGameTestContext context, int id, int stage, boolean open) {
		context.runOnClient(client -> {
			var mob = (SensitiveMob) client.level.getEntity(id);
			var renderer = (SensitiveRenderer) client.getEntityRenderDispatcher().getRenderer(mob);
			var state = renderer.createRenderState();
			renderer.extractRenderState(mob, state, 0);
			var model = renderer.getModel();
			model.setupAnim(state);
			var root = model.root();
			var body = root.getChild("body");
			for (var part : model.allParts()) {
				if ((part.hasChild("blight1") && part.getChild("blight1").visible != (stage >= 1))
						|| (part.hasChild("blight2") && part.getChild("blight2").visible != (stage >= 2))) {
					throw new AssertionError("incorrect blight visibility in stage " + stage);
				}
			}
			if (state.folderBacking != mob.folderBacking() || state.folderMelee != mob.folderMeleeTicks()
					|| state.folderCharge != mob.folderChargeTicks()
					|| Math.abs(state.flash - mob.folderChargeTicks() / (float) FolderCombat.CHARGE_TICKS) > .001f) {
				throw new AssertionError("incorrect combat animation or glow for stage " + stage);
			}
			if (state.infection != stage || mob.folderOpen() != open || body.getChild("core").visible != open) {
				throw new AssertionError("incorrect focus pose for stage " + stage + ", expected open=" + open);
			}
		});
	}
}
