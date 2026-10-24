package dev.veldar.sign;

import io.netty.buffer.ByteBuf;

import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;

/**
 * One sign of the player's row as the client is told it: the id (which picks the sprite sign/&lt;path&gt; of the id's
 * namespace and the name sign.&lt;namespace&gt;.&lt;path&gt; of the lang file), the whole time of its ring in ticks (0: no ring),
 * the ticks left now, and a number written on it (-1: none).
 */
public record Sign(Identifier id, int total, int remaining, int number) {
	public static final int NO_NUMBER = -1;

	public static final StreamCodec<ByteBuf, Sign> STREAM_CODEC = StreamCodec.composite(
		Identifier.STREAM_CODEC, Sign::id,
		ByteBufCodecs.VAR_INT, Sign::total,
		ByteBufCodecs.VAR_INT, Sign::remaining,
		ByteBufCodecs.VAR_INT, sign -> sign.number + 1,
		(id, total, remaining, shifted) -> new Sign(id, total, remaining, shifted - 1));

	public Sign {
		total = Math.max(0, total);
		remaining = Math.max(0, Math.min(remaining, total));
		number = Math.max(NO_NUMBER, number);
	}

	public boolean hasRing() {
		return total > 0;
	}

	public boolean hasNumber() {
		return number != NO_NUMBER;
	}

	// The sprite of the sign: assets/<namespace>/textures/gui/sprites/sign/<path>.png
	public Identifier sprite() {
		return Identifier.fromNamespaceAndPath(id.getNamespace(), "sign/" + id.getPath());
	}

	// The lang key of the sign's name
	public String nameKey() {
		return nameKey(id);
	}

	public static String nameKey(Identifier id) {
		return "sign." + id.getNamespace() + "." + id.getPath();
	}
}
