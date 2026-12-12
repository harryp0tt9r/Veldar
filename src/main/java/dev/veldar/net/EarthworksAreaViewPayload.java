package dev.veldar.net;

import java.util.UUID;

import io.netty.buffer.ByteBuf;

import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.veldar.Veldar;

/** The current saved area, returned after validating the held shovel. */
public record EarthworksAreaViewPayload(UUID requestId, String area, boolean accepted) implements CustomPacketPayload {
	public static final Type<EarthworksAreaViewPayload> TYPE = new Type<>(Veldar.id("earthworks_area_view"));
	public static final StreamCodec<ByteBuf, EarthworksAreaViewPayload> STREAM_CODEC = StreamCodec.composite(
		UUIDUtil.STREAM_CODEC, EarthworksAreaViewPayload::requestId,
		ByteBufCodecs.stringUtf8(24), EarthworksAreaViewPayload::area,
		ByteBufCodecs.BOOL, EarthworksAreaViewPayload::accepted,
		EarthworksAreaViewPayload::new);

	@Override
	public Type<EarthworksAreaViewPayload> type() {
		return TYPE;
	}
}
