package dev.veldar.client;

import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

import dev.veldar.net.SignsPayload;
import dev.veldar.sign.Sign;

/**
 * The client's view of its own signs row, from SignsPayload (the server decides what hangs on the player): the signs in the order
 * they came and the ticks their rings had left when the payload arrived, counted down on the client tick so the ring runs
 * smoothly between payloads. One immutable list in a volatile field, replaced whole; cleared with the connection.
 */
public final class ClientSigns {
	/** A sign with the client tick its ring runs out at (counted from when it was told). */
	public record Shown(Sign sign, long arrived) {
	}

	private static volatile List<Shown> signs = List.of();
	private static long ticks;

	private ClientSigns() {
	}

	public static void register() {
		ClientPlayNetworking.registerGlobalReceiver(SignsPayload.TYPE, (payload, context) -> receive(payload));
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> clear());
		ClientTickEvents.END_CLIENT_TICK.register(ClientSigns::tick);
	}

	private static void tick(Minecraft client) {
		advance(client.isPaused());
	}

	/** One client tick (public for the tests). A paused single-player game counts nothing: the server's clock stands still, and so must the rings. */
	public static void advance(boolean paused) {
		if (!paused) ticks++;
	}

	/** The payload arrived (render thread): the row is what it says. The client test calls this too, as if a server had sent it. */
	public static void receive(SignsPayload payload) {
		long now = ticks;
		signs = payload.signs().stream().map(sign -> new Shown(sign, now)).toList();
	}

	public static void clear() {
		signs = List.of();
	}

	public static List<Shown> get() {
		return signs;
	}

	static boolean hasActive(Identifier id, float partialTick) {
		for (Shown shown : signs) {
			if (shown.sign().id().equals(id)) return !shown.sign().hasRing() || remaining(shown, partialTick) > 0;
		}
		return false;
	}

	/** The ticks the ring of the sign has left now, counted down from what the server said; 0 for a sign with no ring. */
	public static int remaining(Shown shown, float partialTick) {
		Sign sign = shown.sign();
		if (!sign.hasRing()) return 0;
		float gone = (ticks - shown.arrived()) + partialTick;
		return Math.max(0, Math.round(sign.remaining() - gone));
	}
}
