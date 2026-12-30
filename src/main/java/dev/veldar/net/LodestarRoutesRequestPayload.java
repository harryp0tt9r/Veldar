package dev.veldar.net;

import java.util.UUID;

import io.netty.buffer.ByteBuf;

import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.veldar.Veldar;

public record LodestarRoutesRequestPayload(UUID instance, int page) implements CustomPacketPayload {
	public static final Type<LodestarRoutesRequestPayload> TYPE = new Type<>(Veldar.id("lodestar_routes_request"));
	public static final StreamCodec<ByteBuf, LodestarRoutesRequestPayload> STREAM_CODEC = StreamCodec.composite(
		UUIDUtil.STREAM_CODEC, LodestarRoutesRequestPayload::instance,
		ByteBufCodecs.VAR_INT, LodestarRoutesRequestPayload::page,
		LodestarRoutesRequestPayload::new);

	@Override
	public Type<LodestarRoutesRequestPayload> type() {
		return TYPE;
	}
}
