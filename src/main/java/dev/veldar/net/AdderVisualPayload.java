package dev.veldar.net;

import java.util.List;
import java.util.UUID;

import io.netty.buffer.ByteBuf;

import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

import dev.veldar.Veldar;

/** The latest authoritative head and recent turns, newest point first. An empty trail removes the visual. */
public record AdderVisualPayload(UUID id, Identifier dimension, List<Vec3> trail, float travel, float progress,
		boolean striking, boolean ending) implements CustomPacketPayload {
	public static final Type<AdderVisualPayload> TYPE = new Type<>(Veldar.id("adder_visual"));
	public static final int MAX_POINTS = 24;
	public static final double BODY_LENGTH = 42.0 * 0.75 / 16.0;
	public static final StreamCodec<ByteBuf, AdderVisualPayload> STREAM_CODEC = StreamCodec.composite(
		UUIDUtil.STREAM_CODEC, AdderVisualPayload::id,
		Identifier.STREAM_CODEC, AdderVisualPayload::dimension,
		Vec3.STREAM_CODEC.apply(ByteBufCodecs.list(MAX_POINTS)), AdderVisualPayload::trail,
		ByteBufCodecs.FLOAT, AdderVisualPayload::travel,
		ByteBufCodecs.FLOAT, AdderVisualPayload::progress,
		ByteBufCodecs.BOOL, AdderVisualPayload::striking,
		ByteBufCodecs.BOOL, AdderVisualPayload::ending,
		AdderVisualPayload::new);

	@Override
	public Type<AdderVisualPayload> type() {
		return TYPE;
	}
}
