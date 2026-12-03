package dev.veldar.net;

import io.netty.buffer.ByteBuf;

import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.veldar.Veldar;

// Serverbound configuration veldar:version_reply: the client's mod version, the answer to the hello
public record VersionReplyPayload(String version) implements CustomPacketPayload {
	public static final Type<VersionReplyPayload> TYPE = new Type<>(Veldar.id("version_reply"));

	public static final StreamCodec<ByteBuf, VersionReplyPayload> STREAM_CODEC = ByteBufCodecs.stringUtf8(VersionHelloPayload.MAX_LENGTH)
		.map(VersionReplyPayload::new, VersionReplyPayload::version);

	@Override
	public Type<VersionReplyPayload> type() {
		return TYPE;
	}
}
