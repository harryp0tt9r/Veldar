package dev.veldar.net;

import io.netty.buffer.ByteBuf;

import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.veldar.Veldar;

/**
 * Clientbound play veldar:mana, to the player's own client only (docs/dev/MANA_CORE.md, «Storage, calculation,
 * packets»): the Ether now and the reserve in hundredths, the rate in hundredths per second, the cold zone (0 until
 * 0.3.5) and flags. The server decides everything; the client only draws and shows what it was told.
 */
public record ManaPayload(int centi, int maxCenti, int rateCentiPerSec, byte zone, byte flags) implements CustomPacketPayload {
	public static final Type<ManaPayload> TYPE = new Type<>(Veldar.id("mana"));

	// Flags: this payload follows a spend, a drop or a drain (not a regeneration tick); the bed still warms
	// (60 s after a respawn, «Ложе греет»). Bit 2 is reserved for the second wind (0.3.5)
	public static final byte FLAG_SPENT = 1;
	public static final byte FLAG_BED_WARM = 2;

	public static final StreamCodec<ByteBuf, ManaPayload> STREAM_CODEC = StreamCodec.composite(
		ByteBufCodecs.VAR_INT, ManaPayload::centi,
		ByteBufCodecs.VAR_INT, ManaPayload::maxCenti,
		ByteBufCodecs.VAR_INT, ManaPayload::rateCentiPerSec,
		ByteBufCodecs.BYTE, ManaPayload::zone,
		ByteBufCodecs.BYTE, ManaPayload::flags,
		ManaPayload::new);

	public boolean spent() {
		return (flags & FLAG_SPENT) != 0;
	}

	public boolean bedWarm() {
		return (flags & FLAG_BED_WARM) != 0;
	}

	public boolean full() {
		return centi >= maxCenti;
	}

	@Override
	public Type<ManaPayload> type() {
		return TYPE;
	}
}
