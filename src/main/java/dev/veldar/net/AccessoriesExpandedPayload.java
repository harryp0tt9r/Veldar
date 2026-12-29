package dev.veldar.net;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.veldar.Veldar;

public record AccessoriesExpandedPayload(boolean expanded) implements CustomPacketPayload {
	public static final Type<AccessoriesExpandedPayload> TYPE = new Type<>(Veldar.id("accessories_expanded"));
	public static final StreamCodec<ByteBuf, AccessoriesExpandedPayload> STREAM_CODEC = StreamCodec.composite(
		ByteBufCodecs.BOOL, AccessoriesExpandedPayload::expanded, AccessoriesExpandedPayload::new);

	@Override
	public Type<AccessoriesExpandedPayload> type() {
		return TYPE;
	}
}
