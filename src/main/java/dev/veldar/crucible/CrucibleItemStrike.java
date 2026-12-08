package dev.veldar.crucible;

import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import dev.veldar.VeldarPermissions;
import dev.veldar.access.AccessService;

public final class CrucibleItemStrike {
	// Model bounds are checked on the client. The server verifies an independent envelope limited to the cup's column.
	public static final double MAX_HORIZONTAL_RADIUS = 0.49;
	public static final double MAX_VERTICAL_RADIUS = 0.47;

	private CrucibleItemStrike() {
	}

	public static Vec3 anchor(CrucibleBlockEntity crucible, long gameTime, float partialTick) {
		SmallCrucibleAnimation animation = crucible.getSmallAnimation();
		double progress = animation == null ? -1 : animation.progress(gameTime, partialTick);
		return Vec3.atLowerCornerOf(crucible.getBlockPos()).add(CrucibleItemPose.center(progress, crucible.getRiteRise()));
	}

	public static boolean strike(ServerPlayer player, BlockPos pos, UUID revision) {
		ServerLevel level = player.level();
		if (player.isRemoved() || !player.isAlive() || player.isSpectator()
			|| !player.isWithinBlockInteractionRange(pos, 1)
			|| !level.mayInteract(player, pos)
			|| player.blockActionRestricted(level, pos, player.gameMode.getGameModeForPlayer())) return false;
		LevelChunk chunk = level.getChunkSource().getChunkNow(SectionPos.blockToSectionCoord(pos.getX()),
			SectionPos.blockToSectionCoord(pos.getZ()));
		if (chunk == null || !(chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK) instanceof CrucibleBlockEntity crucible)
			|| crucible.isRemoved() || !revision.equals(crucible.strikeRevision())) return false;
		boolean admin = VeldarPermissions.isAdmin(player);
		if (!crucible.canTakeItem(player.getUUID(), admin)) return false;

		Vec3 eye = player.getEyePosition();
		Vec3 look = player.getLookAngle();
		double reach = player.blockInteractionRange();
		Vec3 end = eye.add(look.scale(reach));
		Vec3 anchor = anchor(crucible, level.getGameTime(), 0);
		AABB envelope = AABB.ofSize(anchor, 2 * MAX_HORIZONTAL_RADIUS, 2 * MAX_VERTICAL_RADIUS, 2 * MAX_HORIZONTAL_RADIUS);
		Vec3 hit = envelope.contains(eye) ? eye : envelope.clip(eye, end).orElse(null);
		if (hit == null) return false;
		// Check to the depth of the displayed item even when the broad server envelope starts in front of a thin wall.
		Vec3 itemDepth = eye.add(look.scale(Math.clamp(anchor.subtract(eye).dot(look), eye.distanceTo(hit), reach)));
		if (!clearPath(level, player, eye, itemDepth)) return false;
		var held = player.getMainHandItem();
		if (AccessService.isMasterStack(held) && !AccessService.canUse(player, held).granted()) return false;

		return CrucibleService.dropDisplayedItem(level, crucible, player, admin, anchor);
	}

	private static boolean clearPath(ServerLevel level, ServerPlayer player, Vec3 eye, Vec3 hit) {
		// Stop at the item, with no chunk lookups beyond it or targets behind an unloaded chunk.
		boolean crossesMissingChunk = BlockGetter.traverseBlocks(eye, hit, level,
			(world, pos) -> world.getChunkSource().getChunkNow(SectionPos.blockToSectionCoord(pos.getX()),
				SectionPos.blockToSectionCoord(pos.getZ())) == null ? Boolean.TRUE : null,
			world -> Boolean.FALSE);
		if (crossesMissingChunk) return false;
		HitResult block = level.clip(new ClipContext(eye, hit, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
		return block.getType() == HitResult.Type.MISS && ProjectileUtil.getEntityHitResult(player, eye, hit,
			new AABB(eye, hit).inflate(1), Entity::isPickable, eye.distanceToSqr(hit)) == null;
	}
}
