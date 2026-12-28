package dev.veldar.crucible;

import static dev.veldar.crucible.CrucibleItemPose.offeringTime;

import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

import dev.veldar.item.VeldarBlocks;

/** Floor inlays are projected by the center, without changing any blocks below the rite. */
final class CrucibleFloor {
	private CrucibleFloor() {
	}

	static void extract(Level level, BlockPos center, CrucibleRenderer.State state, @Nullable SmallCrucibleAnimation animation) {
		state.floorLines = 0;
		state.pulseOffset = null;
		state.pulseProgress = 0;
		state.pulseColor = 0;
		if (animation == null) {
			if (!complete(level, center, CrucibleLayout.SMALL)) return;
			state.floorLines = (complete(level, center, CrucibleLayout.LARGE)
				? CrucibleLayout.LARGE : CrucibleLayout.SMALL).pedestals().size();
			return;
		}
		state.floorLines = (animation.large() ? CrucibleLayout.LARGE : CrucibleLayout.SMALL).pedestals().size();
		int count = animation.offerings().size();
		double sequence = offeringTime(state.smallProgress, 0, count);
		int index = (int) Math.floor(sequence);
		if (index < 0 || index >= count) return;
		double t = SmallCrucibleEffects.flight(sequence - index);
		if (t < 0 || t > 1) return;
		state.pulseOffset = animation.offerings().get(index).subtract(center);
		state.pulseProgress = t;
		state.pulseColor = animation.offeringColor(index) & 0xFFFFFF;
	}

	private static boolean complete(Level level, BlockPos center, CrucibleLayout layout) {
		for (BlockPos offset : layout.pedestals()) {
			if (!level.getBlockState(center.offset(offset)).is(VeldarBlocks.PEDESTAL)) return false;
		}
		return true;
	}

	static void submit(PoseStack stack, SubmitNodeCollector collector, CrucibleRenderer.State state) {
		if (state.floorLines == 0) return;
		var layout = state.floorLines == CrucibleLayout.LARGE.pedestals().size() ? CrucibleLayout.LARGE : CrucibleLayout.SMALL;
		BlockPos pulse = state.pulseOffset;
		double progress = state.pulseProgress;
		int color = state.pulseColor;
		collector.submitCustomGeometry(stack, RenderTypes.debugQuads(), (pose, out) -> {
			for (BlockPos offset : layout.pedestals()) {
				// All rows lie two blocks out, so the open floor spans the middle half of each ray.
				strip(pose, out, offset, .25, .75, .079, .008F, 0xA7214142);
				strip(pose, out, offset, .25, .75, .032, .011F, 0xC178BFAF);
				if (!offset.equals(pulse)) continue;
				double head = .75 - .5 * progress;
				strip(pose, out, offset, Math.max(.25, head - .045), .75, .045, .014F, 0xA0000000 | color);
				strip(pose, out, offset, Math.max(.25, head - .045), Math.min(.75, head + .045),
					.089, .017F, 0xFF000000 | color);
			}
		});
	}

	private static void strip(PoseStack.Pose pose, VertexConsumer out, BlockPos offset,
			double start, double end, double halfWidth, float y, int color) {
		int x = offset.getX(), z = offset.getZ();
		double scale = halfWidth / Math.sqrt(x * x + z * z);
		double dx = -z * scale, dz = x * scale;
		double x0 = .5 + x * start, z0 = .5 + z * start;
		double x1 = .5 + x * end, z1 = .5 + z * end;
		out.addVertex(pose, (float) (x0 - dx), y, (float) (z0 - dz)).setColor(color);
		out.addVertex(pose, (float) (x0 + dx), y, (float) (z0 + dz)).setColor(color);
		out.addVertex(pose, (float) (x1 + dx), y, (float) (z1 + dz)).setColor(color);
		out.addVertex(pose, (float) (x1 - dx), y, (float) (z1 - dz)).setColor(color);
	}
}
