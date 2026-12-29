package dev.veldar.net;

import java.util.UUID;

import io.netty.buffer.ByteBuf;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.veldar.Veldar;

public record RecallMenuRequestPayload(UUID requestId, int page) implements CustomPacketPayload {
	public static final Type<RecallMenuRequestPayload> TYPE = new Type<>(Veldar.id("recall_menu_request"));
	public static final StreamCodec<ByteBuf, RecallMenuRequestPayload> STREAM_CODEC = StreamCodec.composite(
		UUIDUtil.STREAM_CODEC, RecallMenuRequestPayload::requestId,
		ByteBufCodecs.VAR_INT, RecallMenuRequestPayload::page,
		RecallMenuRequestPayload::new);

	@Override
	public Type<RecallMenuRequestPayload> type() {
		return TYPE;
	}
}
