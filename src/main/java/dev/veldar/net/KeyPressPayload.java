package dev.veldar.net;

import io.netty.buffer.ByteBuf;

import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.veldar.Veldar;
import dev.veldar.power.PowerKey;

/**
 * Serverbound play veldar:key_press: the client pressed X, Z or H (one payload per down-edge, VeldarKeys). The key goes by
 * its name, so a name of up to MAX_NAME characters the server does not know (a key of a later version) arrives as NONE
 * and is rejected by the handler instead of failing the connection; a longer name fails the decode, which drops the
 * connection, and only a modified client sends one.
 */
public record KeyPressPayload(PowerKey key) implements CustomPacketPayload {
	public static final int MAX_NAME = 16;
	public static final Type<KeyPressPayload> TYPE = new Type<>(Veldar.id("key_press"));

	public static final StreamCodec<ByteBuf, KeyPressPayload> STREAM_CODEC = ByteBufCodecs.stringUtf8(MAX_NAME)
		.map(name -> new KeyPressPayload(PowerKey.byName(name)), payload -> payload.key().getSerializedName());

	@Override
	public Type<KeyPressPayload> type() {
		return TYPE;
	}
}
