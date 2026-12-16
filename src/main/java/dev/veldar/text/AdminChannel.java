package dev.veldar.text;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import dev.veldar.Veldar;

/**
 * Audit events go to the server log. Explicit commands answer their own source.
 * Reports of things that keep happening (void rescues) go through sendThrottled.
 */
public final class AdminChannel {
	// Five minutes: the window of a repeated report about the same thing
	public static final int REPORT_WINDOW = 6000;
	private static final int RECENT_SIZE = 64;
	private static final int THROTTLE_PRUNE_SIZE = 1024;

	private static final Deque<String> RECENT = new ArrayDeque<>();
	private static final Map<String, Long> LAST_SENT = new HashMap<>();

	private AdminChannel() {
	}

	public static void send(MinecraftServer server, Component message) {
		send(server, message, null);
	}

	// Keep the existing signature for audit callers that pass the command source.
	public static void send(MinecraftServer server, Component message, @Nullable ServerPlayer except) {
		String text = message.getString();
		Veldar.LOGGER.info("[Veldar] {}", text);
		synchronized (RECENT) {
			RECENT.addLast(text);
			while (RECENT.size() > RECENT_SIZE) RECENT.removeFirst();
		}
	}

	// Sends unless the same key went out less than window ticks ago; true when sent
	public static boolean sendThrottled(MinecraftServer server, String key, int window, Component message) {
		long now = server.getTickCount();
		synchronized (LAST_SENT) {
			Long last = LAST_SENT.get(key);
			if (last != null && now - last < window && now >= last) return false;
			if (LAST_SENT.size() >= THROTTLE_PRUNE_SIZE) LAST_SENT.values().removeIf(t -> now - t >= REPORT_WINDOW || now < t);
			LAST_SENT.put(key, now);
		}
		send(server, message);
		return true;
	}

	// The last messages as plain text, oldest first (tests)
	public static List<String> recent() {
		synchronized (RECENT) {
			return new ArrayList<>(RECENT);
		}
	}
}
