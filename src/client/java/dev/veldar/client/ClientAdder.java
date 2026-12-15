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

/** Plays back the traveled arc with a small buffer so bursts do not reset the rendered position. */
public final class ClientAdder {
	private static final int BUFFER_TICKS = 2;
	private static final int STALE_TICKS = 12;
	private static final int STRIKE_TICKS = 2;
	private static final double EPSILON = 1E-5;
	private static final double[] JOINTS = {0, 4.5, 10, 16, 22, 27, 31, 35, 38, 42};
	private static final Map<UUID, Frame> FRAMES = new HashMap<>();
	private static @Nullable ClientLevel level;
	private static long tick;

	private static final class Frame {
		AdderVisualPayload data;
		long received;
		double speed;
		double length;
		double previous;
		double position;
		long ended = -1;

		Frame(AdderVisualPayload data) {
			update(data);
			previous = position = Math.max(0, data.progress() - data.travel());
		}

		void update(AdderVisualPayload incoming) {
			data = incoming;
			received = tick;
			if (incoming.travel() > EPSILON) speed = Math.max(speed * 0.9, incoming.travel());
			length = 0;
			for (int i = 1; i < data.trail().size(); i++) length += data.trail().get(i - 1).distanceTo(data.trail().get(i));
		}

		boolean advance() {
			previous = position;
			long age = tick - received;
			int buffered = data.ending() ? 0 : (int) Math.max(0, BUFFER_TICKS + 1 - age);
			double target = data.progress() - buffered * speed;
			double oldest = Math.max(0, data.progress() - length);
			position = Math.max(oldest, Math.min(position + speed * 1.5, Math.max(position, target)));
			if (data.ending() && data.progress() - position <= EPSILON && ended < 0) ended = tick;
			return (ended >= 0 && tick - ended >= STRIKE_TICKS) || age > STALE_TICKS;
		}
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
			else {
				Frame frame = FRAMES.get(payload.id());
				if (frame == null) FRAMES.put(payload.id(), new Frame(payload));
				else frame.update(payload);
			}
		});
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> syncLevel(null));
		ClientTickEvents.END_LEVEL_TICK.register(current -> {
			syncLevel(current);
			tick++;
			FRAMES.values().removeIf(Frame::advance);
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
		var data = frame.data;
		double distanceTraveled = frame.previous + (frame.position - frame.previous) * partialTick;
		double lag = Math.max(0, data.progress() - distanceTraveled);
		double bodyLength = AdderVisualPayload.BODY_LENGTH;
		double available = Math.max(0, frame.length - lag);
		Vec3 head = sample(data.trail(), lag);
		var joints = new ArrayList<Vec3>(JOINTS.length);
		joints.add(head);
		for (int i = 1; i < JOINTS.length; i++) {
			double back = JOINTS[i] * bodyLength / JOINTS[JOINTS.length - 1];
			double at = lag + back;
			if (back > available) {
				// Waiting at the impact point and the portion still emerging use the same coil at the origin.
				joints.add(coil(data.trail().getLast(), back - available));
				continue;
			}
			Vec3 center = sample(data.trail(), at);
			Vec3 tangent = sample(data.trail(), at + 0.06).subtract(sample(data.trail(), Math.max(0, at - 0.06))).normalize();
			Vec3 side = new Vec3(-tangent.z, 0, tangent.x);
			double envelope = Math.min(Math.min(back, 0.45), Math.max(0, available - back));
			double sway = (Math.sin(back * 7 - distanceTraveled * 6) - Math.sin(-distanceTraveled * 6)) * envelope * 0.13;
			joints.add(center.add(side.scale(sway)));
		}
		return new Pose(data.id(), head, List.copyOf(joints), data.striking() && lag <= EPSILON);
	}

	private static Vec3 coil(Vec3 origin, double back) {
		double radius = 0.24;
		double angle = back / radius;
		return origin.add(radius * (1 - Math.cos(angle)), back * 0.025, radius * Math.sin(angle));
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
