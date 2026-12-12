package dev.veldar.net;

import java.util.UUID;

import io.netty.buffer.ByteBuf;

import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.veldar.Veldar;

/** Acknowledges one contour after the client submits it for drawing. */
public record EarthworksPreviewSeenPayload(UUID preview) implements CustomPacketPayload {
	public static final Type<EarthworksPreviewSeenPayload> TYPE = new Type<>(Veldar.id("earthworks_preview_seen"));
	public static final StreamCodec<ByteBuf, EarthworksPreviewSeenPayload> STREAM_CODEC =
		UUIDUtil.STREAM_CODEC.map(EarthworksPreviewSeenPayload::new, EarthworksPreviewSeenPayload::preview);

	@Override
	public Type<EarthworksPreviewSeenPayload> type() {
		return TYPE;
	}
}
