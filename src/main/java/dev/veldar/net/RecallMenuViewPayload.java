package dev.veldar.net;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import io.netty.buffer.ByteBuf;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.veldar.Veldar;
import dev.veldar.recall.RecallSelection;

public record RecallMenuViewPayload(UUID requestId, int page, int lastPage, List<Entry> entries) implements CustomPacketPayload {
	public static final int PAGE_SIZE = 4;
	public static final int NAME_LIMIT = 128;
	public static final Type<RecallMenuViewPayload> TYPE = new Type<>(Veldar.id("recall_menu_view"));
	public static final StreamCodec<ByteBuf, RecallMenuViewPayload> STREAM_CODEC = StreamCodec.composite(
		UUIDUtil.STREAM_CODEC, RecallMenuViewPayload::requestId,
		ByteBufCodecs.VAR_INT, RecallMenuViewPayload::page,
		ByteBufCodecs.VAR_INT, RecallMenuViewPayload::lastPage,
		Entry.CODEC.apply(ByteBufCodecs.list(PAGE_SIZE)), RecallMenuViewPayload::entries,
		RecallMenuViewPayload::new);

	public record Entry(RecallSelection.Key key, Optional<String> name, boolean primary) {
		private static final StreamCodec<ByteBuf, Entry> CODEC = StreamCodec.composite(
			RecallSelection.Key.STREAM_CODEC, Entry::key,
			ByteBufCodecs.optional(ByteBufCodecs.stringUtf8(NAME_LIMIT)), Entry::name,
			ByteBufCodecs.BOOL, Entry::primary,
			Entry::new);
	}

	public RecallMenuViewPayload {
		entries = List.copyOf(entries);
	}

	@Override
	public Type<RecallMenuViewPayload> type() {
		return TYPE;
	}
}
