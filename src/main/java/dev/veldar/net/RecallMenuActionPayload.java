package dev.veldar.net;

import java.util.UUID;
import java.util.Optional;

import io.netty.buffer.ByteBuf;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.veldar.Veldar;
import dev.veldar.recall.RecallSelection;

public record RecallMenuActionPayload(UUID requestId, int page, RecallSelection.Key key, boolean setPrimary, Optional<String> name)
		implements CustomPacketPayload {
	public static final Type<RecallMenuActionPayload> TYPE = new Type<>(Veldar.id("recall_menu_action"));
	public static final StreamCodec<ByteBuf, RecallMenuActionPayload> STREAM_CODEC = StreamCodec.composite(
		UUIDUtil.STREAM_CODEC, RecallMenuActionPayload::requestId,
		ByteBufCodecs.VAR_INT, RecallMenuActionPayload::page,
		RecallSelection.Key.STREAM_CODEC, RecallMenuActionPayload::key,
		ByteBufCodecs.BOOL, RecallMenuActionPayload::setPrimary,
		ByteBufCodecs.optional(ByteBufCodecs.stringUtf8(RecallMenuViewPayload.NAME_LIMIT)), RecallMenuActionPayload::name,
		RecallMenuActionPayload::new);

	@Override
	public Type<RecallMenuActionPayload> type() {
		return TYPE;
	}
}
