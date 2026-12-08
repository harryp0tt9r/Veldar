package dev.veldar.net;

import java.util.UUID;

import io.netty.buffer.ByteBuf;

import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.veldar.Veldar;

public record CrucibleStrikePayload(BlockPos pos, UUID revision) implements CustomPacketPayload {
	public static final Type<CrucibleStrikePayload> TYPE = new Type<>(Veldar.id("crucible_strike"));
	public static final StreamCodec<ByteBuf, CrucibleStrikePayload> STREAM_CODEC = StreamCodec.composite(
		BlockPos.STREAM_CODEC, CrucibleStrikePayload::pos,
		UUIDUtil.STREAM_CODEC, CrucibleStrikePayload::revision,
		CrucibleStrikePayload::new);

	@Override
	public Type<CrucibleStrikePayload> type() {
		return TYPE;
	}
}
