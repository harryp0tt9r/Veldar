package dev.veldar.client;

import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.world.phys.shapes.Shapes;

import dev.veldar.net.EarthworksPreviewPayload;
import dev.veldar.net.EarthworksPreviewSeenPayload;

/** Outline of the private, still valid server preview. */
public final class ClientEarthworks {
	private static final int COLOR = 0xfff1bd61;
	private static final VoxelShape OUTLINE = Shapes.box(.018, .018, .018, .982, .982, .982);
	private static @Nullable ClientLevel level;
	private static List<BlockPos> cells = List.of();
	private static @Nullable UUID awaitingAcknowledgement;
	private static int remaining;

	private ClientEarthworks() {
	}

	static void register() {
		ClientPlayNetworking.registerGlobalReceiver(EarthworksPreviewPayload.TYPE, (preview, context) -> {
			ClientLevel world = context.client().level;
			syncLevel(world);
			if (world == null || !world.dimension().identifier().equals(preview.dimension())) return;
			cells = preview.cells();
			awaitingAcknowledgement = cells.isEmpty() ? null : preview.preview();
			remaining = preview.ticks();
		});
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> syncLevel(null));
		ClientTickEvents.END_LEVEL_TICK.register(world -> {
			syncLevel(world);
			if (remaining > 0 && --remaining == 0) clear();
		});
		LevelRenderEvents.COLLECT_SUBMITS.register(ClientEarthworks::submit);
	}

	private static void syncLevel(@Nullable ClientLevel current) {
		if (current == level) return;
		level = current;
		clear();
	}

	private static void clear() {
		cells = List.of();
		awaitingAcknowledgement = null;
		remaining = 0;
	}

	public static List<BlockPos> cells() {
		syncLevel(Minecraft.getInstance().level);
		return cells;
	}

	private static void submit(LevelRenderContext context) {
		List<BlockPos> preview = cells();
		if (preview.isEmpty()) return;
		Vec3 camera = context.levelState().cameraRenderState.pos;
		context.submitNodeCollector().submitCustomGeometry(context.poseStack(), RenderTypes.linesDepthBias(), (pose, consumer) -> {
			for (BlockPos pos : preview) {
				double x = pos.getX() - camera.x;
				double y = pos.getY() - camera.y;
				double z = pos.getZ() - camera.z;
				OUTLINE.forAllEdges((x1, y1, z1, x2, y2, z2) -> {
					Vec3 edge = new Vec3(x2 - x1, y2 - y1, z2 - z1).normalize();
					consumer.addVertex(pose, (float) (x + x1), (float) (y + y1), (float) (z + z1)).setColor(COLOR)
						.setNormal(pose, (float) edge.x, (float) edge.y, (float) edge.z).setLineWidth(2.5F);
					consumer.addVertex(pose, (float) (x + x2), (float) (y + y2), (float) (z + z2)).setColor(COLOR)
						.setNormal(pose, (float) edge.x, (float) edge.y, (float) edge.z).setLineWidth(2.5F);
				});
			}
		});
		if (awaitingAcknowledgement != null && ClientPlayNetworking.canSend(EarthworksPreviewSeenPayload.TYPE)) {
			ClientPlayNetworking.send(new EarthworksPreviewSeenPayload(awaitingAcknowledgement));
			awaitingAcknowledgement = null;
		}
	}
}
