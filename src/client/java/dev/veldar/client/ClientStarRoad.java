package dev.veldar.client;

import org.jspecify.annotations.Nullable;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

import dev.veldar.net.StarRoadStepPayload;

/** Smooths only the camera. The local player and the server still use the ordinary position corrections. */
public final class ClientStarRoad {
	private static final long STEP_NANOS = 50_000_000;
	private static @Nullable Pending pending;
	private static @Nullable Segment segment;

	private record Pending(LocalPlayer player, StarRoadStepPayload step) {
	}

	private record Segment(LocalPlayer player, Vec3 from, Vec3 to, long start) {
	}

	private ClientStarRoad() {
	}

	public static void register() {
		ClientPlayNetworking.registerGlobalReceiver(StarRoadStepPayload.TYPE,
			(step, context) -> pending = new Pending(context.player(), step));
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
			pending = null;
			segment = null;
		});
	}

	public static void corrected(LocalPlayer player, Vec3 destination) {
		Pending marker = pending;
		pending = null;
		if (marker == null || marker.player() != player || !marker.step().to().equals(destination)
			|| !destination.equals(player.position())) {
			segment = null;
			return;
		}
		long now = System.nanoTime();
		Vec3 from = marker.step().from();
		// If two corrections arrive close together, continue from the current rendered point.
		if (segment != null && segment.player() == player && segment.to().equals(from)) {
			Vec3 previous = cameraFeet(player, now);
			if (previous != null) from = previous;
		}
		segment = new Segment(player, from, destination, now);
	}

	public static @Nullable Vec3 cameraFeet(LocalPlayer player) {
		return cameraFeet(player, System.nanoTime());
	}

	private static @Nullable Vec3 cameraFeet(LocalPlayer player, long now) {
		Segment active = segment;
		if (active == null || active.player() != player) return null;
		long elapsed = now - active.start();
		if (elapsed >= STEP_NANOS) return null;
		return active.from().lerp(active.to(), elapsed / (double) STEP_NANOS);
	}
}
