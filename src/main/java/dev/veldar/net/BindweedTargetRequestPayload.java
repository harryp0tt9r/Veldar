package dev.veldar.net;

import java.util.Optional;
import java.util.UUID;

import io.netty.buffer.ByteBuf;

import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.veldar.Veldar;

/** View when write is false. A write with no ore restores Auto. */
public record BindweedTargetRequestPayload(UUID requestId, UUID instance, boolean write, Optional<String> ore)
		implements CustomPacketPayload {
	public static final Type<BindweedTargetRequestPayload> TYPE = new Type<>(Veldar.id("bindweed_target_request"));
	public static final StreamCodec<ByteBuf, BindweedTargetRequestPayload> STREAM_CODEC = StreamCodec.composite(
		UUIDUtil.STREAM_CODEC, BindweedTargetRequestPayload::requestId,
		UUIDUtil.STREAM_CODEC, BindweedTargetRequestPayload::instance,
		ByteBufCodecs.BOOL, BindweedTargetRequestPayload::write,
		ByteBufCodecs.optional(ByteBufCodecs.STRING_UTF8), BindweedTargetRequestPayload::ore,
		BindweedTargetRequestPayload::new);

	@Override
	public Type<BindweedTargetRequestPayload> type() {
		return TYPE;
	}
}
