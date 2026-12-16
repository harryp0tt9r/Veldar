package dev.veldar.net;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import org.jspecify.annotations.Nullable;

import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.resources.Identifier;
import net.minecraft.server.network.ConfigurationTask;
import net.minecraft.util.StringUtil;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationNetworking;

import dev.veldar.Veldar;
import dev.veldar.text.Texts;

/**
 * The version handshake (FT-C17): registry sync never compares mod versions, so a client with another build of the mod
 * that registers the same ids would join. In the configuration phase the server asks every client for its version
 * (a configuration task) and lets in only the same one; a client that cannot take the question (no mod, or no channel)
 * is turned away at once. Both happen in a phase of BEFORE_CONFIGURE ahead of Fabric's registry sync, which would
 * otherwise turn such a client away first with its own English text or fail it on the missing entries, and the version
 * task is the first early task. The reasons are Russian on the client even without the mod's lang file: the server's
 * own text is the fallback. Configuration handlers run on the network thread; nothing here touches the world.
 */
public final class VersionCheck {
	public static final ConfigurationTask.Type KEY = new ConfigurationTask.Type(Veldar.id("version_check").toString());
	// The phase of BEFORE_CONFIGURE that runs before the default one, where registry sync listens
	public static final Identifier PHASE = Veldar.id("version_check");

	// Clients let through since the start (tests)
	private static final AtomicInteger ACCEPTED = new AtomicInteger();

	private VersionCheck() {
	}

	/** The play protocol can change between development builds of the same mod version. */
	public static String protocolVersion() {
		return Veldar.version() + "+protocol.11";
	}

	// Sends the server's version; the task ends when the client's reply is in
	public record VersionTask(String serverVersion) implements ConfigurationTask {
		@Override
		public void start(Consumer<Packet<?>> sender) {
			sender.accept(ServerConfigurationNetworking.createClientboundPacket(new VersionHelloPayload(serverVersion)));
		}

		@Override
		public Type type() {
			return KEY;
		}
	}

	// After VeldarNetworking: the payload types must be registered first
	public static void init() {
		ServerConfigurationConnectionEvents.BEFORE_CONFIGURE.addPhaseOrdering(PHASE, Event.DEFAULT_PHASE);
		ServerConfigurationConnectionEvents.BEFORE_CONFIGURE.register(PHASE, (listener, server) ->
			configure(ServerConfigurationNetworking.canSend(listener, VersionHelloPayload.TYPE), listener::addTask, listener::disconnect));
		ServerConfigurationNetworking.registerGlobalReceiver(VersionReplyPayload.TYPE, (payload, context) ->
			reply(payload.version(), context.packetListener()::disconnect, () -> context.packetListener().completeTask(KEY)));
	}

	// A client that can take the question gets the version task; one that cannot is turned away
	public static void configure(boolean canAsk, Consumer<ConfigurationTask> addTask, Consumer<Component> disconnect) {
		if (canAsk) {
			addTask.accept(new VersionTask(protocolVersion()));
			return;
		}
		Veldar.LOGGER.info("[Veldar] клиент без мода не впущен");
		disconnect.accept(compare(Veldar.version(), null).orElseThrow());
	}

	// The client's answer: the same version ends the task, any other turns the client away
	public static void reply(String version, Consumer<Component> disconnect, Runnable complete) {
		Optional<Component> refusal = compare(protocolVersion(), version);
		if (refusal.isPresent()) {
			Veldar.LOGGER.info("[Veldar] клиент с версией мода {} не впущен (на сервере {})", printable(version), protocolVersion());
			disconnect.accept(refusal.get());
			return;
		}
		ACCEPTED.incrementAndGet();
		complete.run();
	}

	// The client's string as the log shows it: without control characters, so a line break cannot forge a log line
	public static String printable(String version) {
		return StringUtil.filterText(version);
	}

	/**
	 * Why a client with this version may not join, or empty when it may: the same version passes; no version (no mod) and
	 * a different one are refused with a reason that names the versions.
	 */
	public static Optional<Component> compare(String server, @Nullable String client) {
		if (client == null || client.isBlank()) return Optional.of(text(Texts.VERSION_MISSING, server));
		if (!client.equals(server)) return Optional.of(text(Texts.VERSION_MISMATCH, server, client));
		return Optional.empty();
	}

	// The key with the server's own Russian text as the fallback, for a client that lacks the key
	private static Component text(String key, Object... args) {
		return Component.translatableWithFallback(key, Language.getInstance().getOrDefault(key), args);
	}

	public static int accepted() {
		return ACCEPTED.get();
	}
}
