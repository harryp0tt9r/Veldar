package dev.veldar.sensitive;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import dev.veldar.Veldar;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

final class SensitiveFatigue extends SavedData {
	private static final long DECAY = 3 * 60 * 20;
	private static final long WINDOW = 60 * 60 * 20;

	private record Site(long cell, long nextDecay, List<Long> kills) {
		private static final Codec<Site> CODEC = RecordCodecBuilder.create(i -> i.group(
			Codec.LONG.fieldOf("cell").forGetter(Site::cell),
			Codec.LONG.fieldOf("next_decay").forGetter(Site::nextDecay),
			Codec.LONG.listOf().fieldOf("kills").forGetter(Site::kills)
		).apply(i, Site::new));

		Site at(long now) {
			int removed = 0;
			while (removed < kills.size() && kills.get(removed) <= now - WINDOW) removed++;
			long decaySteps = now < nextDecay ? 0 : 1 + (now - nextDecay) / DECAY;
			removed = (int)Math.min(kills.size(), Math.max(removed, decaySteps));
			return removed == 0 ? this : new Site(cell, nextDecay + decaySteps * DECAY,
				List.copyOf(kills.subList(removed, kills.size())));
		}
	}

	static final Codec<SensitiveFatigue> CODEC = Site.CODEC.listOf().xmap(SensitiveFatigue::new,
		data -> List.copyOf(data.sites.values()));
	private static final SavedDataType<SensitiveFatigue> TYPE = new SavedDataType<>(
		Veldar.id("sensitive_fatigue"), () -> new SensitiveFatigue(List.of()), CODEC, null);

	private final Map<Long, Site> sites = new HashMap<>();

	SensitiveFatigue(List<Site> sites) {
		for (Site site : sites) this.sites.put(site.cell(), site);
	}

	static SensitiveFatigue get(ServerLevel level) {
		// This service only runs in the Overworld.
		return level.getServer().getDataStorage().computeIfAbsent(TYPE);
	}

	private static long key(BlockPos pos) {
		return ChunkPos.pack(pos.getX() >> 6, pos.getZ() >> 6);
	}

	double multiplier(BlockPos pos, long now) {
		Site site = sites.get(key(pos));
		return site == null ? 1.0 : Math.pow(0.5, site.at(now).kills().size() / 8.0);
	}

	void record(BlockPos pos, long now) {
		long cell = key(pos);
		Site old = sites.get(cell);
		if (old != null) old = old.at(now);
		List<Long> kills = old == null ? new ArrayList<>() : new ArrayList<>(old.kills());
		long nextDecay = kills.isEmpty() ? now + DECAY : old.nextDecay();
		kills.add(now);
		sites.put(cell, new Site(cell, nextDecay, List.copyOf(kills)));
		setDirty();
	}

	void prune(long now) {
		var entries = sites.entrySet().iterator();
		while (entries.hasNext()) {
			var entry = entries.next();
			Site current = entry.getValue();
			Site updated = current.at(now);
			if (updated.kills().isEmpty()) entries.remove();
			else if (updated == current) continue;
			else entry.setValue(updated);
			setDirty();
		}
	}
}
