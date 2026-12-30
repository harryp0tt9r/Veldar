package dev.veldar.net;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import io.netty.buffer.ByteBuf;

import net.minecraft.core.GlobalPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.veldar.Veldar;
import dev.veldar.hearth.HearthNames;

public record LodestarRoutesPayload(UUID instance, int requestedPage, int page, int pageCount, boolean personalTravel,
		Optional<Route> home, List<Route> personal) implements CustomPacketPayload {
	public static final int PAGE_SIZE = 3;
	public static final Type<LodestarRoutesPayload> TYPE = new Type<>(Veldar.id("lodestar_routes"));
	public static final StreamCodec<ByteBuf, LodestarRoutesPayload> STREAM_CODEC = StreamCodec.composite(
		UUIDUtil.STREAM_CODEC, LodestarRoutesPayload::instance,
		ByteBufCodecs.VAR_INT, LodestarRoutesPayload::requestedPage,
		ByteBufCodecs.VAR_INT, LodestarRoutesPayload::page,
		ByteBufCodecs.VAR_INT, LodestarRoutesPayload::pageCount,
		ByteBufCodecs.BOOL, LodestarRoutesPayload::personalTravel,
		ByteBufCodecs.optional(Route.STREAM_CODEC), LodestarRoutesPayload::home,
		Route.STREAM_CODEC.apply(ByteBufCodecs.list(PAGE_SIZE)), LodestarRoutesPayload::personal,
		LodestarRoutesPayload::new);

	public record Route(GlobalPos point, String name) {
		private static final StreamCodec<ByteBuf, Route> STREAM_CODEC = StreamCodec.composite(
			GlobalPos.STREAM_CODEC, Route::point,
			ByteBufCodecs.stringUtf8(HearthNames.LIMIT), Route::name,
			Route::new);
	}

	public LodestarRoutesPayload {
		personal = List.copyOf(personal);
	}

	@Override
	public Type<LodestarRoutesPayload> type() {
		return TYPE;
	}
}
