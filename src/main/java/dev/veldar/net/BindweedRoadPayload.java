package dev.veldar.net;

import io.netty.buffer.ByteBuf;

import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

import dev.veldar.Veldar;

/** The Ether expected to drain over the next ten seconds of a Bindweed road, in hundredths. */
public record BindweedRoadPayload(int forecastCenti) implements CustomPacketPayload {
	public static final Type<BindweedRoadPayload> TYPE = new Type<>(Veldar.id("bindweed_road"));
	public static final StreamCodec<ByteBuf, BindweedRoadPayload> STREAM_CODEC = ByteBufCodecs.VAR_INT
		.map(BindweedRoadPayload::new, BindweedRoadPayload::forecastCenti);

	public static void send(ServerPlayer player, int forecastCenti) {
		if (player instanceof FakePlayer) return;
		if (ServerPlayNetworking.canSend(player, TYPE)) {
			ServerPlayNetworking.send(player, new BindweedRoadPayload(forecastCenti));
		}
	}

	@Override
	public Type<BindweedRoadPayload> type() {
		return TYPE;
	}
}
