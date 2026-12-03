package dev.veldar.net;

import io.netty.buffer.ByteBuf;

import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.veldar.Veldar;

// Clientbound configuration veldar:version_hello: the server's mod version, sent by the version task (VersionCheck)
public record VersionHelloPayload(String version) implements CustomPacketPayload {
	public static final int MAX_LENGTH = 64;
	public static final Type<VersionHelloPayload> TYPE = new Type<>(Veldar.id("version_hello"));

	public static final StreamCodec<ByteBuf, VersionHelloPayload> STREAM_CODEC = ByteBufCodecs.stringUtf8(MAX_LENGTH)
		.map(VersionHelloPayload::new, VersionHelloPayload::version);

	@Override
	public Type<VersionHelloPayload> type() {
		return TYPE;
	}
}
