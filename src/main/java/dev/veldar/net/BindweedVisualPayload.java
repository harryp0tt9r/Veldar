package dev.veldar.net;

import java.util.List;
import java.util.UUID;

import io.netty.buffer.ByteBuf;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import dev.veldar.Veldar;

/** Active route, a timed arrival marker (empty cells), or removal (zero ticks). */
public record BindweedVisualPayload(UUID id, Identifier dimension, List<BlockPos> cells, Marker marker,
		int elapsed, int ticksLeft, int progress) implements CustomPacketPayload {
	public static final Type<BindweedVisualPayload> TYPE = new Type<>(Veldar.id("bindweed_visual"));
	public static final int REVEAL_TICKS = 50;
	public static final int WINDOW = 9;
	private static final int MAX_CELLS = 49;

	public record Marker(BlockPos face, Direction outward, Direction towardOre, boolean barrier) {
		static final StreamCodec<ByteBuf, Marker> STREAM_CODEC = StreamCodec.composite(
			BlockPos.STREAM_CODEC, Marker::face,
			Direction.STREAM_CODEC, Marker::outward,
			Direction.STREAM_CODEC, Marker::towardOre,
			ByteBufCodecs.BOOL, Marker::barrier,
			Marker::new);
	}

	public static final StreamCodec<ByteBuf, BindweedVisualPayload> STREAM_CODEC = StreamCodec.composite(
		UUIDUtil.STREAM_CODEC, BindweedVisualPayload::id,
		Identifier.STREAM_CODEC, BindweedVisualPayload::dimension,
		BlockPos.STREAM_CODEC.apply(ByteBufCodecs.list(MAX_CELLS)), BindweedVisualPayload::cells,
		Marker.STREAM_CODEC, BindweedVisualPayload::marker,
		ByteBufCodecs.VAR_INT, BindweedVisualPayload::elapsed,
		ByteBufCodecs.VAR_INT, BindweedVisualPayload::ticksLeft,
		ByteBufCodecs.VAR_INT, BindweedVisualPayload::progress,
		BindweedVisualPayload::new);

	@Override
	public Type<BindweedVisualPayload> type() {
		return TYPE;
	}
}
