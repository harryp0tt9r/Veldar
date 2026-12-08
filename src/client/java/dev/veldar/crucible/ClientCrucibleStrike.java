package dev.veldar.crucible;

import org.jspecify.annotations.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

import dev.veldar.net.CrucibleStrikePayload;

public final class ClientCrucibleStrike {
	private static final double ITEM_SCALE = .65;
	private static final double TARGET_PADDING = .015;

	private ClientCrucibleStrike() {
	}

	public static boolean attack(Minecraft minecraft) {
		LocalPlayer player = minecraft.player;
		if (player == null || minecraft.level == null || player.isSpectator()
			|| minecraft.getCameraEntity() != player || !ClientPlayNetworking.canSend(CrucibleStrikePayload.TYPE)) return false;
		Vec3 eye = player.getEyePosition();
		Vec3 end = eye.add(player.getLookAngle().scale(player.blockInteractionRange()));
		HitResult block = minecraft.level.clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
		if (block.getType() == HitResult.Type.BLOCK) end = block.getLocation();
		HitResult vanilla = minecraft.hitResult;
		if (vanilla != null && vanilla.getType() == HitResult.Type.ENTITY
			&& eye.distanceToSqr(vanilla.getLocation()) < eye.distanceToSqr(end)) {
			end = eye.add(player.getLookAngle().scale(eye.distanceTo(vanilla.getLocation())));
		}

		Ray ray = new Ray(minecraft, eye, end);
		CrucibleStrikePayload strike = BlockGetter.traverseBlocks(eye, end, ray, Ray::findItemInColumn, ignored -> null);
		if (strike == null) return false;

		// Attack input is handled before LocalPlayer sends the normal end-of-tick move.
		player.connection.send(new ServerboundMovePlayerPacket.PosRot(player.getX(), player.getY(), player.getZ(),
			player.getYRot(), player.getXRot(), player.onGround(), player.horizontalCollision));
		ClientPlayNetworking.send(strike);
		return true;
	}

	private record Ray(Minecraft minecraft, Vec3 eye, Vec3 end) {
		@Nullable CrucibleStrikePayload findItemInColumn(BlockPos cell) {
			// Any visible model is clipped to the block column and can rise into either of the next two cells.
			for (int below = 0; below <= 2; below++) {
				BlockPos pos = cell.below(below);
				if (minecraft.level.getBlockEntity(pos) instanceof CrucibleBlockEntity crucible
					&& !crucible.getItem().isEmpty() && crucible.hasStrikeRevision()
					&& intersects(crucible)) return new CrucibleStrikePayload(pos.immutable(), crucible.strikeRevision());
			}
			return null;
		}

		private boolean intersects(CrucibleBlockEntity crucible) {
			var level = minecraft.level;
			BlockPos pos = crucible.getBlockPos();
			float partialTick = minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(false);
			Vec3 anchor = CrucibleItemStrike.anchor(crucible, level.getGameTime(), partialTick);
			AABB envelope = AABB.ofSize(anchor, 2 * CrucibleItemStrike.MAX_HORIZONTAL_RADIUS,
				2 * CrucibleItemStrike.MAX_VERTICAL_RADIUS, 2 * CrucibleItemStrike.MAX_HORIZONTAL_RADIUS);
			if (!envelope.contains(eye) && !envelope.contains(end) && envelope.clip(eye, end).isEmpty()) return false;
			ItemStackRenderState state = new ItemStackRenderState();
			minecraft.getItemModelResolver().updateForTopItem(state, crucible.getItem(), ItemDisplayContext.FIXED,
				level, null, pos.hashCode());
			if (state.isEmpty()) return false;
			SmallCrucibleAnimation animation = crucible.getSmallAnimation();
			double progress = animation == null ? -1 : animation.progress(level.getGameTime(), partialTick);
			float inverseYaw = (float) Math.toRadians(-CrucibleItemPose.centerYaw(progress));
			Vec3 localEye = eye.subtract(anchor).yRot(inverseYaw).scale(1 / ITEM_SCALE);
			Vec3 localEnd = end.subtract(anchor).yRot(inverseYaw).scale(1 / ITEM_SCALE);
			AABB model = state.getModelBoundingBox().inflate(TARGET_PADDING / ITEM_SCALE);
			return model.contains(localEye) || model.clip(localEye, localEnd).isPresent();
		}
	}
}
