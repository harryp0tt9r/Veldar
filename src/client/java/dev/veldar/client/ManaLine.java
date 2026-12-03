package dev.veldar.client;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

import dev.veldar.net.ManaPayload;

/**
 * INTERIM until the drop gauge of step 0.2.5: the Ether payload fills ClientMana and, when it follows a spend, a drop or a
 * drain that lowered the Ether (flag «spent», which regeneration payloads never carry), the action bar shows «Эфир: N из
 * M» through the vanilla overlay message. A server action bar message that arrived in the last 40 ticks wins (the power
 * notices): the line is then simply skipped. The check is made at the end of the client tick, so the order the payload and
 * the notice arrived in does not matter.
 */
final class ManaLine {
	// Server action bar messages younger than this many client ticks keep the action bar
	static final int SERVER_MESSAGE_WINDOW = 40;

	private static final long LONG_AGO = Long.MIN_VALUE / 2;

	private static long tick;
	private static long lastServerMessage = LONG_AGO;
	private static boolean pending;

	private ManaLine() {
	}

	static void register() {
		ClientPlayNetworking.registerGlobalReceiver(ManaPayload.TYPE, (payload, context) -> receive(payload));
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> clear());
		ClientTickEvents.END_CLIENT_TICK.register(ManaLine::tick);
		// Overlay messages from the server (the power notices); ours go through the HUD directly and never come here
		ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
			if (overlay) lastServerMessage = tick;
		});
	}

	/** The payload arrived (render thread): the view first, then the wish to show the line if the Ether went down. */
	static void receive(ManaPayload payload) {
		ClientMana.View before = ClientMana.get();
		ClientMana.set(payload);
		if (payload.spent() && before != null && payload.centi() < before.centi()) pending = true;
	}

	static void clear() {
		ClientMana.clear();
		pending = false;
		lastServerMessage = LONG_AGO;
	}

	private static void tick(Minecraft client) {
		tick++;
		if (!pending) return;
		pending = false;
		ClientMana.View view = ClientMana.get();
		if (view == null || client.player == null) return;
		// Power notices win
		if (tick - lastServerMessage < SERVER_MESSAGE_WINDOW) return;
		client.gui.hud.setOverlayMessage(ClientMana.line(view, ChatFormatting.GOLD), false);
	}

	// Tests: whether a line waits for the end of the tick
	static boolean pending() {
		return pending;
	}
}
