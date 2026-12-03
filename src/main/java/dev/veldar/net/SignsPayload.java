package dev.veldar.net;

import java.util.List;

import io.netty.buffer.ByteBuf;

import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.veldar.Veldar;
import dev.veldar.sign.Sign;

/**
 * Clientbound play veldar:signs, to the player's own client only: every sign that hangs on him now, in the order they came
 * (the first is the rightmost of the row). Sent whole on every change, at login, after a respawn and after a change of world.
 */
public record SignsPayload(List<Sign> signs) implements CustomPacketPayload {
	public static final Type<SignsPayload> TYPE = new Type<>(Veldar.id("signs"));
	// More than any row shows; the client draws the first six
	public static final int MAX_SIGNS = 16;

	public static final StreamCodec<ByteBuf, SignsPayload> STREAM_CODEC = Sign.STREAM_CODEC
		.apply(ByteBufCodecs.list(MAX_SIGNS))
		.map(SignsPayload::new, SignsPayload::signs);

	public SignsPayload {
		signs = List.copyOf(signs.size() > MAX_SIGNS ? signs.subList(0, MAX_SIGNS) : signs);
	}

	@Override
	public Type<SignsPayload> type() {
		return TYPE;
	}
}
