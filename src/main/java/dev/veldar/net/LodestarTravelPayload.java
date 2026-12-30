package dev.veldar.net;

import java.util.Optional;
import java.util.UUID;

import io.netty.buffer.ByteBuf;

import net.minecraft.core.GlobalPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.veldar.Veldar;

/** An empty selection uses the common Hearth. A personal position must match a server-owned binding. */
public record LodestarTravelPayload(UUID instance, Optional<GlobalPos> personal) implements CustomPacketPayload {
	public static final Type<LodestarTravelPayload> TYPE = new Type<>(Veldar.id("lodestar_travel"));
	public static final StreamCodec<ByteBuf, LodestarTravelPayload> STREAM_CODEC = StreamCodec.composite(
		UUIDUtil.STREAM_CODEC, LodestarTravelPayload::instance,
		ByteBufCodecs.optional(GlobalPos.STREAM_CODEC), LodestarTravelPayload::personal,
		LodestarTravelPayload::new);

	@Override
	public Type<LodestarTravelPayload> type() {
		return TYPE;
	}
}
