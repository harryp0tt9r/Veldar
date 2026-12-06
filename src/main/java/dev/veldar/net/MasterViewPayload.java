package dev.veldar.net;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import io.netty.buffer.ByteBuf;

import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Grant;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;

/**
 * Clientbound play veldar:master_view: what the client needs of the registry to draw master tooltips anywhere (chests,
 * frames, other players). Sent on join and to everyone after every registry change.
 */
public record MasterViewPayload(Map<Identifier, Entry> entries) implements CustomPacketPayload {
	public static final int MAX_ENTRIES = 64;
	public static final Type<MasterViewPayload> TYPE = new Type<>(Veldar.id("master_view"));

	public static final StreamCodec<ByteBuf, MasterViewPayload> STREAM_CODEC = ByteBufCodecs.<ByteBuf, Identifier, Entry, Map<Identifier, Entry>>map(
			HashMap::new, Identifier.STREAM_CODEC, Entry.STREAM_CODEC, MAX_ENTRIES)
		.map(MasterViewPayload::new, MasterViewPayload::entries);

	// One master as the client sees it, including the issued stack ID for old creative previews
	public record Entry(UUID instance, Optional<Grant> owner, List<Grant> allowed, int stage) {
		public static final StreamCodec<ByteBuf, Entry> STREAM_CODEC = StreamCodec.composite(
			UUIDUtil.STREAM_CODEC, Entry::instance,
			ByteBufCodecs.optional(Grant.STREAM_CODEC), Entry::owner,
			Grant.STREAM_CODEC.apply(ByteBufCodecs.list(ArtifactData.MAX_ALLOWED)), Entry::allowed,
			ByteBufCodecs.VAR_INT, Entry::stage,
			Entry::new);

		public Entry {
			allowed = List.copyOf(allowed);
			stage = Mth.clamp(stage, 0, ArtifactData.MAX_STAGE);
		}

		public static Entry of(MasterEntry e) {
			return new Entry(e.instance(), e.owner(), e.allowed(), e.stage());
		}

		public boolean grants(UUID player) {
			if (owner.isPresent() && owner.get().id().equals(player)) return true;
			for (Grant g : allowed) {
				if (g.id().equals(player)) return true;
			}
			return false;
		}
	}

	public MasterViewPayload {
		entries = Map.copyOf(entries);
	}

	// The registry projection; past the stream limit the rest is left out (known masters come first) and logged
	public static MasterViewPayload of(MasterRegistry registry) {
		Map<Identifier, Entry> view = new LinkedHashMap<>();
		for (Map.Entry<Identifier, MasterEntry> e : registry.entries().entrySet()) {
			if (view.size() == MAX_ENTRIES) {
				Veldar.LOGGER.warn("[Veldar] в реестре больше {} мастеров: клиенты видят только первых", MAX_ENTRIES);
				break;
			}
			view.put(e.getKey(), Entry.of(e.getValue()));
		}
		return new MasterViewPayload(view);
	}

	@Override
	public Type<MasterViewPayload> type() {
		return TYPE;
	}
}
