package dev.veldar.power;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.GlobalPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

import dev.veldar.Veldar;
import dev.veldar.artifact.Artifacts;
import dev.veldar.data.RuntimeState;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.item.VeldarItems;
import dev.veldar.serpent.Bindweed;

/**
 * A key press from a client (KeyPressPayload, on the server thread): X, Z and H are dispatched (PowerKey.dispatched; NONE
 * and a key name this side does not know are dropped); spectators and dead players are ignored; at most MAX_PRESSES per
 * WINDOW ticks per player go through, all keys together, the rest are dropped silently except X to release a live Bindweed trail (the client already sends one
 * press per down-edge, so this only stops a modified client). The held use key (0.2.13, handleHeld) is a press of the same
 * throttle: it starts one power of the main-hand item through PowerDispatcher.dispatchHeld.
 */
public final class KeyPressHandler {
	public static final int WINDOW = 20;
	public static final int MAX_PRESSES = 10;

	private KeyPressHandler() {
	}

	// The report of the dispatched press; null when the press was rejected, ignored or dropped
	public static @Nullable DispatchReport handle(ServerPlayer player, PowerKey key) {
		if (!key.dispatched()) {
			Veldar.LOGGER.debug("[Veldar] {}: клавиша {} отклонена", player.getPlainTextName(), key);
			return null;
		}
		if (player.isSpectator() || !player.isAlive()) return null;
		RuntimeState state = VeldarAttachments.runtime(player);
		if (!state.admitPress(player.level().getServer().getTickCount(), WINDOW, MAX_PRESSES)
			&& (key != PowerKey.X || !Bindweed.active(player))) return null;
		DispatchReport report = PowerDispatcher.dispatch(player, key, LoadoutService.get(player));
		state.setLastReport(report);
		return report;
	}

	// The travel screen is another way to press the Lodestar, with the same shared input budget.
	public static @Nullable DispatchReport travel(ServerPlayer player, UUID instance, @Nullable GlobalPos personal) {
		if (player.isSpectator() || !player.isAlive()) return null;
		RuntimeState state = VeldarAttachments.runtime(player);
		if (!state.admitPress(player.level().getServer().getTickCount(), WINDOW, MAX_PRESSES)) return null;
		var star = player.getMainHandItem();
		var data = Artifacts.data(star);
		if (!star.is(VeldarItems.LODESTAR) || data == null || !instance.equals(data.instance())) return null;
		DispatchReport report = PowerDispatcher.travel(player, personal);
		state.setLastReport(report);
		return report;
	}

	// The use key held with the item of this power in the main hand; null when the press was ignored or dropped
	public static @Nullable DispatchReport handleHeld(ServerPlayer player, Identifier power) {
		if (player.isSpectator() || !player.isAlive()) return null;
		RuntimeState state = VeldarAttachments.runtime(player);
		if (!state.admitPress(player.level().getServer().getTickCount(), WINDOW, MAX_PRESSES)) return null;
		DispatchReport report = PowerDispatcher.dispatchHeld(player, power, LoadoutService.get(player));
		state.setLastReport(report);
		return report;
	}
}
