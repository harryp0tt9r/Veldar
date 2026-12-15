package dev.veldar.grave;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import dev.veldar.Veldar;

final class ObeliskCorruptionData extends SavedData {
	record Source(long id, int conversions, int containedTicks, long worked, List<Long> fence) {
		static final Codec<Source> CODEC = RecordCodecBuilder.create(i -> i.group(
			Codec.LONG.fieldOf("id").forGetter(Source::id),
			Codec.INT.fieldOf("conversions").forGetter(Source::conversions),
			Codec.INT.fieldOf("contained_ticks").forGetter(Source::containedTicks),
			Codec.LONG.fieldOf("worked").forGetter(Source::worked),
			Codec.LONG.listOf().optionalFieldOf("fence", List.of()).forGetter(Source::fence)
		).apply(i, Source::new));
	}

	private static final Codec<ObeliskCorruptionData> CODEC = RecordCodecBuilder.create(i -> i.group(
		Codec.BOOL.optionalFieldOf("enabled", true).forGetter(data -> data.enabled),
		Source.CODEC.listOf().fieldOf("sources").forGetter(data -> new ArrayList<>(data.sources.values()))
	).apply(i, ObeliskCorruptionData::new));
	private static final SavedDataType<ObeliskCorruptionData> TYPE = new SavedDataType<>(Veldar.id("corruption"),
		() -> new ObeliskCorruptionData(true, List.of()), CODEC, null);

	private final Map<Long, Source> sources = new HashMap<>();
	private boolean enabled;

	private ObeliskCorruptionData(boolean enabled, List<Source> sources) {
		this.enabled = enabled;
		for (Source source : sources) this.sources.put(source.id(), source);
	}

	static ObeliskCorruptionData get(MinecraftServer server) {
		return server.getDataStorage().computeIfAbsent(TYPE);
	}

	Source source(long id) {
		return sources.getOrDefault(id, new Source(id, 0, 0, 0, List.of()));
	}

	void put(Source source) {
		sources.put(source.id(), source);
		setDirty();
	}

	void remove(long id) {
		if (sources.remove(id) != null) setDirty();
	}

	boolean enabled() {
		return enabled;
	}

	void disable() {
		enabled = false;
		setDirty();
	}
}
