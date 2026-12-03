package dev.veldar.net;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

import dev.veldar.data.MasterRegistry;
import dev.veldar.power.KeyPressHandler;

/**
 * Payload types of the mod, registered in common init before any receiver (both sides need the codec): the registry
 * view (0.1.8), the key press and the version handshake (0.1.10). Then the key press receiver; the handshake's own
 * receiver is VersionCheck's.
 */
public final class VeldarNetworking {
	private VeldarNetworking() {
	}

	public static void init() {
		PayloadTypeRegistry.clientboundPlay().register(MasterViewPayload.TYPE, MasterViewPayload.STREAM_CODEC);
		PayloadTypeRegistry.serverboundPlay().register(KeyPressPayload.TYPE, KeyPressPayload.STREAM_CODEC);
		PayloadTypeRegistry.clientboundConfiguration().register(VersionHelloPayload.TYPE, VersionHelloPayload.STREAM_CODEC);
		PayloadTypeRegistry.serverboundConfiguration().register(VersionReplyPayload.TYPE, VersionReplyPayload.STREAM_CODEC);
		// Play handlers already run on the server thread
		ServerPlayNetworking.registerGlobalReceiver(KeyPressPayload.TYPE, (payload, context) -> KeyPressHandler.handle(context.player(), payload.key()));
	}

	// Players without the channel (test mock players) get nothing
	public static void sendView(ServerPlayer player, MasterViewPayload view) {
		if (ServerPlayNetworking.canSend(player, MasterViewPayload.TYPE)) ServerPlayNetworking.send(player, view);
	}

	public static void broadcastView(MinecraftServer server, MasterRegistry registry) {
		MasterViewPayload view = MasterViewPayload.of(registry);
		for (ServerPlayer player : PlayerLookup.all(server)) sendView(player, view);
	}
}
