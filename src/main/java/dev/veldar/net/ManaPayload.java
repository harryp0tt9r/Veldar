package dev.veldar.net;

import io.netty.buffer.ByteBuf;

import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.veldar.Veldar;
import dev.veldar.accessory.Accessories;

/**
 * Clientbound play veldar:mana, to the player's own client only (docs/dev/MANA_CORE.md, «Storage, calculation,
 * packets»): the Ether now and flask capacity in hundredths, the rate in hundredths per second, the cold zone and flags.
 * The server decides everything; the client only draws and shows what it was told.
 */
public record ManaPayload(int centi, int maxCenti, int rateCentiPerSec, byte zone, byte flags) implements CustomPacketPayload {
	public static final Type<ManaPayload> TYPE = new Type<>(Veldar.id("mana"));

	// Flags: this payload follows a spend, a drop or a drain (not a regeneration tick); the bed still warms
	// (60 s after a respawn or a stage rite, «Ложе греет»); the second wind is open; this payload is the coalesced
	// message of the drops, the flask's «тик платы» (0.2.5); the Hearth's x3 applies now (the flask's surface pulses)
	public static final byte FLAG_SPENT = 1;
	public static final byte FLAG_BED_WARM = 2;
	public static final byte FLAG_SECOND_WIND = 4;
	public static final byte FLAG_DRIP = 8;
	public static final byte FLAG_HEARTH = 16;
	public static final byte FLAG_BELT = 32;
	private static final int CAUSE_FLAGS = FLAG_SPENT | FLAG_DRIP;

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

	public boolean secondWind() {
		return (flags & FLAG_SECOND_WIND) != 0;
	}

	public boolean drip() {
		return (flags & FLAG_DRIP) != 0;
	}

	public boolean hearth() {
		return (flags & FLAG_HEARTH) != 0;
	}

	public byte stateFlags() {
		return (byte) (flags & ~CAUSE_FLAGS);
	}

	public int personalReserveCenti() {
		return personalReserveCenti(maxCenti, flags);
	}

	public static int personalReserveCenti(int maxCenti, byte flags) {
		int beltBonus = (flags & FLAG_BELT) == 0 ? 0 : Accessories.BELT_CAPACITY_BONUS * 100;
		return Math.max(0, maxCenti - beltBonus);
	}

	public boolean full() {
		return centi >= maxCenti;
	}

	@Override
	public Type<ManaPayload> type() {
		return TYPE;
	}
}
