package dev.veldar.net;

import io.netty.buffer.ByteBuf;

import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.veldar.Veldar;

/**
 * Clientbound play veldar:price_quote, to the player's own client only: the price in hundredths of a power whose key press
 * the server found on cooldown, or the price of an Ether payment that failed. The flask shows it as a slice from the level
 * down and colors a failed payment red.
 */
public record PriceQuotePayload(int centi, byte kind) implements CustomPacketPayload {
	public static final Type<PriceQuotePayload> TYPE = new Type<>(Veldar.id("price_quote"));

	// The power is cooling down; the price is shown as a slice only
	public static final byte COOLDOWN = 0;
	// The press was refused because the Ether is short (or the remainder rule keeps it); the flask flashes red
	public static final byte REFUSED = 1;

	public static final StreamCodec<ByteBuf, PriceQuotePayload> STREAM_CODEC = StreamCodec.composite(
		ByteBufCodecs.VAR_INT, PriceQuotePayload::centi,
		ByteBufCodecs.BYTE, PriceQuotePayload::kind,
		PriceQuotePayload::new);

	public boolean refused() {
		return kind == REFUSED;
	}

	@Override
	public Type<PriceQuotePayload> type() {
		return TYPE;
	}
}
