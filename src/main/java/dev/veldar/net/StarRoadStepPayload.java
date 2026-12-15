package dev.veldar.net;

import io.netty.buffer.ByteBuf;

import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.phys.Vec3;

import dev.veldar.Veldar;

/** Marks the next vanilla position correction as one checked segment of a star flight. */
public record StarRoadStepPayload(Vec3 from, Vec3 to) implements CustomPacketPayload {
	public static final Type<StarRoadStepPayload> TYPE = new Type<>(Veldar.id("star_road_step"));
	public static final StreamCodec<ByteBuf, StarRoadStepPayload> STREAM_CODEC = StreamCodec.composite(
		Vec3.STREAM_CODEC, StarRoadStepPayload::from,
		Vec3.STREAM_CODEC, StarRoadStepPayload::to,
		StarRoadStepPayload::new);

	@Override
	public Type<StarRoadStepPayload> type() {
		return TYPE;
	}
}
