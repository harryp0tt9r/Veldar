package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.ToLongFunction;

import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import dev.veldar.net.SignsPayload;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignService;

/**
 * What the sign tests share (0.2.5): a rig that records every signs payload the server would send, with the player it went to,
 * and takes the clock of the signs from the test. The sender and the clock are global, so a rig is taken and given back inside
 * one synchronous step; the signs of the players it saw are taken off on close.
 */
final class SignTestUtil {
	record Sent(UUID player, SignsPayload payload) {
	}

	static final class Rig implements AutoCloseable {
		final List<Sent> sent = new ArrayList<>();
		private final List<ServerPlayer> seen = new ArrayList<>();
		private final BiConsumer<ServerPlayer, SignsPayload> previousSender;
		private final ToLongFunction<MinecraftServer> previousClock;

		/** The clock of the signs is the given one (a test's own counter), or the server's when null. */
		Rig(ToLongFunction<MinecraftServer> clock) {
			previousSender = SignService.setSender((player, payload) -> {
				sent.add(new Sent(player.getUUID(), payload));
				if (!seen.contains(player)) seen.add(player);
			});
			previousClock = SignService.setClock(clock);
		}

		Rig() {
			this(null);
		}

		// Every payload that went to this player, oldest first
		List<SignsPayload> to(ServerPlayer player) {
			return sent.stream().filter(s -> s.player().equals(player.getUUID())).map(Sent::payload).toList();
		}

		// What the player's client holds now: the last payload that went to him, empty when none did
		List<Sign> row(ServerPlayer player) {
			List<SignsPayload> all = to(player);
			return all.isEmpty() ? List.of() : all.getLast().signs();
		}

		// The sign of this id in the player's row, or null
		Sign sign(ServerPlayer player, Identifier id) {
			return row(player).stream().filter(sign -> sign.id().equals(id)).findFirst().orElse(null);
		}

		// The payloads that went to this player since the last call, and forgets them
		List<SignsPayload> take(ServerPlayer player) {
			List<SignsPayload> out = to(player);
			sent.removeIf(s -> s.player().equals(player.getUUID()));
			return out;
		}

		void clear() {
			sent.clear();
		}

		@Override
		public void close() {
			// Taken off with the sender still the recorder's, so nothing goes to a real network
			for (ServerPlayer player : seen) SignService.clear(player);
			SignService.setSender(previousSender);
			SignService.setClock(previousClock);
		}
	}
}
