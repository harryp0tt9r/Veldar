package dev.veldar.net;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import io.netty.buffer.ByteBuf;

import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import dev.veldar.Veldar;

/** Authoritative selection and the ores available to the requesting player. */
public record BindweedTargetViewPayload(UUID requestId, Optional<String> saved, List<Ore> ores, Status status)
		implements CustomPacketPayload {
	public static final Type<BindweedTargetViewPayload> TYPE = new Type<>(Veldar.id("bindweed_target_view"));
	public static final StreamCodec<ByteBuf, BindweedTargetViewPayload> STREAM_CODEC = StreamCodec.composite(
		UUIDUtil.STREAM_CODEC, BindweedTargetViewPayload::requestId,
		ByteBufCodecs.optional(ByteBufCodecs.STRING_UTF8), BindweedTargetViewPayload::saved,
		Ore.CODEC.apply(ByteBufCodecs.list()), BindweedTargetViewPayload::ores,
		Status.CODEC, BindweedTargetViewPayload::status,
		BindweedTargetViewPayload::new);

	public enum Status {
		OK, ORE_UNAVAILABLE, ARTIFACT_UNAVAILABLE;

		private static final StreamCodec<ByteBuf, Status> CODEC = ByteBufCodecs.idMapper(
			index -> values()[Math.clamp(index, 0, values().length - 1)], Status::ordinal);
	}

	public record Ore(String id, Identifier block, Optional<Identifier> icon) {
		private static final StreamCodec<ByteBuf, Ore> CODEC = StreamCodec.composite(
			ByteBufCodecs.STRING_UTF8, Ore::id,
			Identifier.STREAM_CODEC, Ore::block,
			ByteBufCodecs.optional(Identifier.STREAM_CODEC), Ore::icon,
			Ore::new);
	}

	public BindweedTargetViewPayload {
		ores = List.copyOf(ores);
	}

	@Override
	public Type<BindweedTargetViewPayload> type() {
		return TYPE;
	}
}
