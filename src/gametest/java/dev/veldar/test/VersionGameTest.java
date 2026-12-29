package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.mojang.authlib.GameProfile;

import io.netty.channel.embedded.EmbeddedChannel;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.locale.Language;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundDisconnectPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ConfigurationTask;
import net.minecraft.server.network.ServerConfigurationPacketListenerImpl;
import net.minecraft.server.players.NameAndId;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationConnectionEvents;

import dev.veldar.Veldar;
import dev.veldar.net.VersionCheck;
import dev.veldar.net.VersionHelloPayload;
import dev.veldar.net.VersionReplyPayload;
import dev.veldar.text.Texts;

/**
 * The version handshake (FT-C17): the same protocol build joins, another one or none is turned away with a Russian reason that
 * names the versions, also on a client without the mod's lang file (the server's text is the fallback). The server's
 * two handlers are driven directly, and a client without the mod meets BEFORE_CONFIGURE as Fabric runs it; the full
 * handshake runs in the client test, whose join proves it.
 */
public class VersionGameTest {
	@GameTest
	public void compare(GameTestHelper helper) {
		helper.assertTrue(VersionCheck.compare("0.1.10", "0.1.10").isEmpty(), "the same version joins");
		helper.assertTrue(VersionCheck.compare(Veldar.version(), Veldar.version()).isEmpty(), "this build joins itself");

		Optional<Component> older = VersionCheck.compare("0.1.10", "0.1.9");
		helper.assertTrue(older.isPresent(), "another version is refused");
		helper.assertValueEqual(older.get().getString(),
			"Версия мода «Наследие Велдаров» не совпадает: на сервере 0.1.10, у вас 0.1.9. Поставьте версию сервера.",
			Component.literal("mismatch reason"));
		helper.assertTrue(VersionCheck.compare("0.1.10", "0.1.10-dev").isPresent(), "a suffix is another version");
		helper.assertTrue(VersionCheck.compare("0.3.9.1", "0.3.9").isPresent(), "a local subversion has its own handshake");
		helper.assertTrue(VersionCheck.compare(VersionCheck.protocolVersion(), "0.3.11+protocol.4").isPresent(),
			"the 0.3.11 protocol cannot join the integrated build");
		helper.assertTrue(VersionCheck.compare(VersionCheck.protocolVersion(), Veldar.version() + "+protocol.4").isPresent(),
			"a build of the same mod version with the previous registries cannot join");

		Optional<Component> missing = VersionCheck.compare("0.1.10", null);
		helper.assertTrue(missing.isPresent(), "no mod is refused");
		helper.assertValueEqual(missing.get().getString(), "Для входа нужен мод «Наследие Велдаров» версии 0.1.10.",
			Component.literal("missing reason"));
		helper.assertValueEqual(VersionCheck.compare("0.1.10", " ").map(Component::getString), missing.map(Component::getString),
			Component.literal("a blank version counts as none"));

		// A client without the key still shows the server's Russian text
		TranslatableContents contents = (TranslatableContents) older.get().getContents();
		helper.assertValueEqual(contents.getKey(), Texts.VERSION_MISMATCH, Component.literal("key"));
		helper.assertValueEqual(contents.getFallback(), Language.getInstance().getOrDefault(Texts.VERSION_MISMATCH), Component.literal("fallback"));
		helper.assertTrue(contents.getFallback() != null && contents.getFallback().startsWith("Версия мода"), "a Russian fallback");
		helper.assertValueEqual(((TranslatableContents) missing.get().getContents()).getFallback(),
			Language.getInstance().getOrDefault(Texts.VERSION_MISSING), Component.literal("missing fallback"));
		helper.succeed();
	}

	/**
	 * The server's handlers: a client that cannot take the question is turned away with «missing» and gets no task, one
	 * that can gets the task with the server's version; a reply with another version is turned away naming both and the
	 * task never ends, the same version ends it.
	 */
	@GameTest
	public void handlers(GameTestHelper helper) {
		List<ConfigurationTask> tasks = new ArrayList<>();
		List<String> reasons = new ArrayList<>();
		VersionCheck.configure(false, tasks::add, reason -> reasons.add(reason.getString()));
		helper.assertValueEqual(tasks, List.of(), Component.literal("no task without the channel"));
		helper.assertValueEqual(reasons, List.of("Для входа нужен мод «Наследие Велдаров» версии " + Veldar.version() + "."),
			Component.literal("missing"));
		reasons.clear();
		VersionCheck.configure(true, tasks::add, reason -> reasons.add(reason.getString()));
		helper.assertValueEqual(tasks, List.of(new VersionCheck.VersionTask(VersionCheck.protocolVersion())), Component.literal("the task"));
		helper.assertValueEqual(reasons, List.of(), Component.literal("no refusal with the channel"));

		int[] completed = {0};
		int accepted = VersionCheck.accepted();
		String previousProtocol = Veldar.version() + "+protocol.25";
		VersionCheck.reply(previousProtocol, reason -> reasons.add(reason.getString()), () -> completed[0]++);
		helper.assertValueEqual(reasons, List.of("Версия мода «Наследие Велдаров» не совпадает: на сервере " + VersionCheck.protocolVersion()
			+ ", у вас " + previousProtocol + ". Поставьте версию сервера."), Component.literal("an older protocol of the same release version is refused"));
		helper.assertValueEqual(completed[0], 0, Component.literal("a mismatch never ends the task"));
		reasons.clear();
		VersionCheck.reply(VersionCheck.protocolVersion(), reason -> reasons.add(reason.getString()), () -> completed[0]++);
		helper.assertValueEqual(reasons, List.of(), Component.literal("the same version is let in"));
		helper.assertValueEqual(completed[0], 1, Component.literal("the task ends"));
		helper.assertValueEqual(VersionCheck.accepted(), accepted + 1, Component.literal("counted"));

		// The client's string goes into the log: a line break must not forge a log line
		helper.assertValueEqual(VersionCheck.printable("0.1.10\r\n[12:00:00] [Server thread/INFO]: x"), "0.1.10[12:00:00] [Server thread/INFO]: x",
			Component.literal("printable"));
		helper.succeed();
	}

	/**
	 * A client without the mod, over an in-memory channel, meets BEFORE_CONFIGURE as Fabric runs it: the version check's
	 * phase comes before registry sync (default phase), so the first and only disconnect it gets is the Russian one, not
	 * Fabric's English «This server requires Fabric...».
	 */
	@GameTest
	public void missingModTurnedAwayFirst(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		NameAndId who = TestUtil.player();
		Connection connection = new Connection(PacketFlow.SERVERBOUND);
		EmbeddedChannel channel = new EmbeddedChannel(connection);
		ServerConfigurationPacketListenerImpl listener = new ServerConfigurationPacketListenerImpl(server, connection,
			CommonListenerCookie.createInitial(new GameProfile(who.id(), who.name()), false));
		ServerConfigurationConnectionEvents.BEFORE_CONFIGURE.invoker().onSendConfiguration(listener, server);
		// The disconnect went out flushed and closed the channel; what was written stays readable
		List<String> reasons = new ArrayList<>();
		for (Object message = channel.readOutbound(); message != null; message = channel.readOutbound()) {
			if (message instanceof ClientboundDisconnectPacket disconnect) reasons.add(disconnect.reason().getString());
		}
		helper.assertValueEqual(reasons, List.of("Для входа нужен мод «Наследие Велдаров» версии " + Veldar.version() + "."),
			Component.literal("disconnect reasons"));
		helper.assertFalse(channel.isOpen(), "the connection is closed");
		helper.succeed();
	}

	// The two configuration payloads carry the version unchanged
	@GameTest
	public void payloads(GameTestHelper helper) {
		helper.assertValueEqual(TestUtil.streamRoundTrip(VersionHelloPayload.STREAM_CODEC, new VersionHelloPayload("0.1.10")),
			new VersionHelloPayload("0.1.10"), Component.literal("hello"));
		helper.assertValueEqual(TestUtil.streamRoundTrip(VersionReplyPayload.STREAM_CODEC, new VersionReplyPayload("0.1.9")),
			new VersionReplyPayload("0.1.9"), Component.literal("reply"));
		helper.assertTrue(Veldar.version().matches("\\d+\\.\\d+\\.\\d+(?:\\.\\d+)?(?:-dev)?"), "a version from gradle.properties: " + Veldar.version());
		helper.assertValueEqual(VersionCheck.KEY.id(), "veldar:version_check", Component.literal("task key"));
		helper.succeed();
	}
}
