package dev.veldar.net;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.veldar.Veldar;

public record RecallPressPayload() implements CustomPacketPayload {
	public static final Type<RecallPressPayload> TYPE = new Type<>(Veldar.id("recall_press"));
	public static final RecallPressPayload INSTANCE = new RecallPressPayload();
	public static final StreamCodec<RegistryFriendlyByteBuf, RecallPressPayload> STREAM_CODEC = StreamCodec.unit(INSTANCE);

	@Override
	public Type<RecallPressPayload> type() {
		return TYPE;
	}
}
