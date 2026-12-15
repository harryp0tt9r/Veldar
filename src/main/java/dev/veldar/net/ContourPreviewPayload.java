package dev.veldar.net;

import java.util.List;
import java.util.UUID;

import io.netty.buffer.ByteBuf;

import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import dev.veldar.Veldar;

public record ContourPreviewPayload(Identifier dimension, UUID preview, List<BlockPos> cuts, List<BlockPos> fills, int ticks)
		implements CustomPacketPayload {
	public static final int LIMIT = 9;
	public static final Type<ContourPreviewPayload> TYPE = new Type<>(Veldar.id("contour_preview"));
	public static final StreamCodec<ByteBuf, ContourPreviewPayload> STREAM_CODEC = StreamCodec.composite(
		Identifier.STREAM_CODEC, ContourPreviewPayload::dimension,
		UUIDUtil.STREAM_CODEC, ContourPreviewPayload::preview,
		BlockPos.STREAM_CODEC.apply(ByteBufCodecs.list(LIMIT)), ContourPreviewPayload::cuts,
		BlockPos.STREAM_CODEC.apply(ByteBufCodecs.list(LIMIT)), ContourPreviewPayload::fills,
		ByteBufCodecs.VAR_INT, ContourPreviewPayload::ticks,
		ContourPreviewPayload::new);

	@Override
	public Type<ContourPreviewPayload> type() {
		return TYPE;
	}
}
