package dev.veldar.sensitive;

import java.util.Locale;
import java.util.UUID;

import dev.veldar.sensitive.SensitiveMob.LostPhase;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.Vec3;

@SuppressWarnings("UnstableApiUsage")
public final class LostClientGameTest extends SensitiveCombatScene {
	@Override
	void encounter(ClientGameTestContext context, TestSingleplayerContext world, Vec3 origin,
			String variant, int stage, int uuidRoll) {
		String prefix = "lost_" + variant + "_";
		Runnable restore = world.getServer().computeOnServer(server -> {
			var level = world.getConnection().getServerPlayer().level();
			var door = BlockPos.containing(origin).north(7);
			level.setBlockAndUpdate(door.above(), Blocks.AIR.defaultBlockState());
			level.setBlockAndUpdate(door, Blocks.AIR.defaultBlockState());
			var lower = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.NORTH);
			var upper = lower.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER);
			level.setBlockAndUpdate(door, lower);
			level.setBlockAndUpdate(door.above(), upper);
			if (level.getBlockState(door) != lower || level.getBlockState(door.above()) != upper) {
				throw new AssertionError("incomplete north-facing door in gallery");
			}
			return LostGameTest.installHome(level, door);
		});
		var lost = world.getServer().computeOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			var level = player.level();
			player.setGameMode(GameType.SURVIVAL);
			player.connection.teleport(origin.x, origin.y, origin.z + 8, 180, 0);
			player.resetFallDistance();
			player.setHealth(player.getMaxHealth());
			var mob = SensitiveKind.LOST.type().create(level, EntitySpawnReason.COMMAND);
			var id = mob.getUUID();
			mob.setUUID(new UUID(id.getMostSignificantBits(), (id.getLeastSignificantBits() & ~7L) | uuidRoll));
			mob.snapTo(origin.add(0, .1, 5), 180, 0);
			mob.setYHeadRot(180);
			mob.setYBodyRot(180);
			mob.setPersistenceRequired();
			level.addFreshEntity(mob);
			return mob;
		});
		int id = lost.getId();
		try {
			capture(context, world, prefix, stage, id, LostPhase.GUIDE, 6);
			capture(context, world, prefix, stage, id, LostPhase.DOOR, 10);
			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				lost.snapTo(origin.add(0, 0, 3), 0, 0);
				SensitivePulses.committed(player, player.level(), player.position(), 3);
			});
			capture(context, world, prefix, stage, id, LostPhase.CURIOUS, 12);
			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				SensitivePulses.committed(player, player.level(), player.position(), 12);
			});
			capture(context, world, prefix, stage, id, LostPhase.STARTLED, 2);
			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				lost.hurtServer(player.level(), player.damageSources().playerAttack(player), 2);
			});
			capture(context, world, prefix, stage, id, LostPhase.CALL, 4);
			capture(context, world, prefix, stage, id, LostPhase.FLEE, 8);
		} finally {
			world.getServer().runOnServer(server -> {
				world.getConnection().getServerPlayer().setGameMode(GameType.SPECTATOR);
				lost.discard();
				restore.run();
			});
		}
	}

	private static void capture(ClientGameTestContext context, TestSingleplayerContext world, String prefix,
			int stage, int id, LostPhase phase, int ticks) {
		String name = prefix + phase.name().toLowerCase(Locale.ROOT);
		boolean moving = phase == LostPhase.GUIDE || phase == LostPhase.FLEE;
		await(context, id, name, 180, (mc, mob) -> mob.lostPhase() == phase && mob.lostPhaseTicks() >= ticks
			&& (!moving || mob.walkAnimation.speed() > .2f));
		phaseShot(context, world, name, () -> {
			var offset = context.computeOnClient(mc -> {
				var mob = (SensitiveMob) mc.level.getEntity(id);
				var renderer = (SensitiveRenderer) mc.getEntityRenderDispatcher().getRenderer(mob);
				var state = renderer.createRenderState();
				renderer.extractRenderState(mob, state, 0);
				var model = renderer.getModel();
				model.setupAnim(state);
				var body = model.root().getChild("body");
				var arm = body.getChild("arm1");
				var hand = arm.getChild("hand");
				var lamp = hand.getChild("lamp");
				float tilt = body.xRot + arm.xRot + hand.xRot + lamp.xRot;
				boolean posed = switch (phase) {
					case GUIDE -> state.walkAnimationSpeed > 0;
					case DOOR -> arm.xRot < -.7f;
					case CURIOUS -> body.getChild("head").zRot > .2f;
					case STARTLED -> body.xRot < -.05f;
					case CALL -> arm.xRot < -1;
					case FLEE -> body.xRot > 0;
					default -> false;
				};
				if (!posed || state.lostPhase != phase || state.infection != stage || Math.abs(tilt) > .45f
						|| lamp.getChild("blight1").visible != (stage >= 1)
						|| lamp.getChild("blight2").visible != (stage >= 2)) {
					throw new AssertionError(name + " unexpected pose at " + state.lostPhase + " tick " + state.lostTicks);
				}
				float yaw = (float)Math.toRadians(-state.bodyRot);
				if (phase == LostPhase.DOOR) return new Vec3(-4.1, .2, -.2).yRot(yaw);
				var view = new Vec3(-2.6, .2, 3.4).yRot(yaw);
				if (phase != LostPhase.CALL && phase != LostPhase.FLEE) return view;
				// The escort can cross the camera line. Keep the real encounter and move the camera.
				var center = mob.position().add(0, 1, 0);
				var others = mc.level.getEntitiesOfClass(SensitiveMob.class, mob.getBoundingBox().inflate(5),
					other -> other != mob);
				for (int degrees : new int[] {0, 30, -30, 55, -55, 90, -90}) {
					var angle = view.yRot((float)Math.toRadians(degrees));
					if (others.stream().noneMatch(other -> other.getBoundingBox().inflate(.48)
							.clip(center, center.add(angle)).isPresent())) return angle;
				}
				return view.add(0, 2, 0);
			});
			trackMob(context, id, 1, offset);
		});
	}
}
