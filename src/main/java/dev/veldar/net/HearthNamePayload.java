package dev.veldar.net;

import java.util.UUID;

import io.netty.buffer.ByteBuf;

import net.minecraft.core.GlobalPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.veldar.Veldar;
import dev.veldar.hearth.HearthNames;

/** The position only guards against a stale edit. It never sets a travel destination. */
public record HearthNamePayload(UUID instance, boolean personal, GlobalPos point, String name) implements CustomPacketPayload {
	public static final Type<HearthNamePayload> TYPE = new Type<>(Veldar.id("hearth_name"));
	public static final StreamCodec<ByteBuf, HearthNamePayload> STREAM_CODEC = StreamCodec.composite(
		UUIDUtil.STREAM_CODEC, HearthNamePayload::instance,
		ByteBufCodecs.BOOL, HearthNamePayload::personal,
		GlobalPos.STREAM_CODEC, HearthNamePayload::point,
		ByteBufCodecs.stringUtf8(HearthNames.LIMIT), HearthNamePayload::name,
		HearthNamePayload::new);

	@Override
	public Type<HearthNamePayload> type() {
		return TYPE;
	}
}
