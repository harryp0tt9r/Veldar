package dev.veldar.net;

import java.util.Optional;
import java.util.UUID;

import io.netty.buffer.ByteBuf;

import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.veldar.Veldar;

/** An empty area reads the player's current selection. */
public record EarthworksAreaRequestPayload(UUID requestId, UUID instance, Optional<String> area)
		implements CustomPacketPayload {
	public static final Type<EarthworksAreaRequestPayload> TYPE = new Type<>(Veldar.id("earthworks_area_request"));
	public static final StreamCodec<ByteBuf, EarthworksAreaRequestPayload> STREAM_CODEC = StreamCodec.composite(
		UUIDUtil.STREAM_CODEC, EarthworksAreaRequestPayload::requestId,
		UUIDUtil.STREAM_CODEC, EarthworksAreaRequestPayload::instance,
		ByteBufCodecs.optional(ByteBufCodecs.stringUtf8(24)), EarthworksAreaRequestPayload::area,
		EarthworksAreaRequestPayload::new);

	@Override
	public Type<EarthworksAreaRequestPayload> type() {
		return TYPE;
	}
}
