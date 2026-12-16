package dev.veldar.net;

import java.util.UUID;

import io.netty.buffer.ByteBuf;

import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.veldar.Veldar;

/** The destination is resolved on the server from the equipped pendant, never from client coordinates. */
public record LodestarTravelPayload(UUID instance, boolean personal) implements CustomPacketPayload {
	public static final Type<LodestarTravelPayload> TYPE = new Type<>(Veldar.id("lodestar_travel"));
	public static final StreamCodec<ByteBuf, LodestarTravelPayload> STREAM_CODEC = StreamCodec.composite(
		UUIDUtil.STREAM_CODEC, LodestarTravelPayload::instance,
		ByteBufCodecs.BOOL, LodestarTravelPayload::personal,
		LodestarTravelPayload::new);

	@Override
	public Type<LodestarTravelPayload> type() {
		return TYPE;
	}
}
