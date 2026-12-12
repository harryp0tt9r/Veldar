package dev.veldar.net;

import java.util.List;

import io.netty.buffer.ByteBuf;

import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import dev.veldar.Veldar;

/** The player's private outline. An empty list clears it. */
public record EarthworksPreviewPayload(Identifier dimension, List<BlockPos> cells, int ticks)
		implements CustomPacketPayload {
	public static final Type<EarthworksPreviewPayload> TYPE = new Type<>(Veldar.id("earthworks_preview"));
	public static final StreamCodec<ByteBuf, EarthworksPreviewPayload> STREAM_CODEC = StreamCodec.composite(
		Identifier.STREAM_CODEC, EarthworksPreviewPayload::dimension,
		BlockPos.STREAM_CODEC.apply(ByteBufCodecs.list(6)), EarthworksPreviewPayload::cells,
		ByteBufCodecs.VAR_INT, EarthworksPreviewPayload::ticks,
		EarthworksPreviewPayload::new);

	@Override
	public Type<EarthworksPreviewPayload> type() {
		return TYPE;
	}
}
