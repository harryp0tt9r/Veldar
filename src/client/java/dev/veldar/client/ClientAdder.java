package dev.veldar.client;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

import dev.veldar.net.AdderVisualPayload;

import org.jspecify.annotations.Nullable;

/** Interpolates the last server tick along the traveled arc, including turns within the tick. */
public final class ClientAdder {
	private static final int STALE_TICKS = 4;
	private static final int ENDING_TICKS = 2;
	private static final double[] JOINTS = {0, 4.5, 10, 16, 22, 27, 31, 35, 38, 42};
	private static final Map<UUID, Frame> FRAMES = new HashMap<>();
	private static @Nullable ClientLevel level;
	private static long tick;

	private record Frame(AdderVisualPayload data, long received) {
	}

	public record Pose(UUID id, Vec3 head, List<Vec3> body, boolean striking) {
	}

	private ClientAdder() {
	}

	static void register() {
		ClientPlayNetworking.registerGlobalReceiver(AdderVisualPayload.TYPE, (payload, context) -> {
			var current = context.client().level;
			syncLevel(current);
			if (current == null || !current.dimension().identifier().equals(payload.dimension())) return;
			if (payload.trail().isEmpty()) FRAMES.remove(payload.id());
			else FRAMES.put(payload.id(), new Frame(payload, tick));
		});
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> syncLevel(null));
		ClientTickEvents.END_LEVEL_TICK.register(current -> {
			syncLevel(current);
			tick++;
			FRAMES.values().removeIf(frame -> tick - frame.received() > (frame.data().ending() ? ENDING_TICKS : STALE_TICKS));
		});
		LevelRenderEvents.COLLECT_SUBMITS.register(AdderRenderer::submit);
	}

	private static void syncLevel(@Nullable ClientLevel current) {
		if (current == level) return;
		FRAMES.clear();
		level = current;
		tick = 0;
	}

	public static List<Pose> poses(float partialTick) {
		syncLevel(Minecraft.getInstance().level);
		if (FRAMES.isEmpty()) return List.of();
		return FRAMES.values().stream().map(frame -> pose(frame, Math.clamp(partialTick, 0, 1))).toList();
	}

	private static Pose pose(Frame frame, float partialTick) {
		var data = frame.data();
		// Once the next client tick passes without a new frame, hold the last authoritative point.
		double lag = tick - frame.received() <= 1 ? data.travel() * (1 - partialTick) : 0;
		double distanceTraveled = data.progress() - lag;
		double length = 0;
		for (int i = 1; i < data.trail().size(); i++) length += data.trail().get(i - 1).distanceTo(data.trail().get(i));
		double bodyLength = Math.clamp(length - lag, 0, AdderVisualPayload.BODY_LENGTH);
		Vec3 head = sample(data.trail(), lag);
		var joints = new ArrayList<Vec3>(JOINTS.length);
		joints.add(head);
		for (int i = 1; i < JOINTS.length; i++) {
			double back = JOINTS[i] * bodyLength / JOINTS[JOINTS.length - 1];
			double at = lag + back;
			Vec3 center = sample(data.trail(), at);
			Vec3 tangent = sample(data.trail(), at + 0.06).subtract(sample(data.trail(), Math.max(0, at - 0.06)));
			Vec3 side = new Vec3(-tangent.z, 0, tangent.x).normalize();
			double sway = (Math.sin(back * 7 - distanceTraveled * 6) - Math.sin(-distanceTraveled * 6))
				* Math.min(back, 0.45) * 0.13;
			joints.add(center.add(side.scale(sway)));
		}
		return new Pose(data.id(), head, List.copyOf(joints), data.striking());
	}

	private static Vec3 sample(List<Vec3> trail, double back) {
		Vec3 newer = trail.getFirst();
		for (int i = 1; i < trail.size(); i++) {
			Vec3 older = trail.get(i);
			double length = newer.distanceTo(older);
			if (back <= length) return newer.lerp(older, back / length);
			back -= length;
			newer = older;
		}
		return newer;
	}

	static double segmentLength(int segment) {
		return (JOINTS[segment + 1] - JOINTS[segment]) * AdderVisualPayload.BODY_LENGTH / JOINTS[JOINTS.length - 1];
	}
}
