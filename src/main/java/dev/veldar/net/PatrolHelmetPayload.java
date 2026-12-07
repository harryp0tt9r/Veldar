package dev.veldar.net;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.veldar.Veldar;

/** Short-lived full-bright trim for an observed Night Hag during its Patrol session. */
public record PatrolHelmetPayload(int entityId, int ticks) implements CustomPacketPayload {
	public static final Type<PatrolHelmetPayload> TYPE = new Type<>(Veldar.id("patrol_helmet"));
	public static final StreamCodec<ByteBuf, PatrolHelmetPayload> STREAM_CODEC = StreamCodec.composite(
		ByteBufCodecs.VAR_INT, PatrolHelmetPayload::entityId, ByteBufCodecs.VAR_INT, PatrolHelmetPayload::ticks, PatrolHelmetPayload::new);

	@Override
	public Type<PatrolHelmetPayload> type() {
		return TYPE;
	}
}
