package dev.veldar.net;

import java.util.Optional;

import io.netty.buffer.ByteBuf;

import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.veldar.Veldar;
import dev.veldar.power.PowerKey;
import dev.veldar.power.PowerPreferences.Choice;

/** NONE requests the screen view. X, Z and H update that key; an empty choice restores automatic order. */
public record AbilityRequestPayload(PowerKey key, Optional<Choice> choice) implements CustomPacketPayload {
	public static final Type<AbilityRequestPayload> TYPE = new Type<>(Veldar.id("ability_request"));
	public static final StreamCodec<ByteBuf, AbilityRequestPayload> STREAM_CODEC = StreamCodec.composite(
		ByteBufCodecs.stringUtf8(4), request -> request.key().getSerializedName(),
		ByteBufCodecs.optional(Choice.STREAM_CODEC), AbilityRequestPayload::choice,
		(name, choice) -> new AbilityRequestPayload(PowerKey.byName(name), choice));

	@Override
	public Type<AbilityRequestPayload> type() {
		return TYPE;
	}
}
