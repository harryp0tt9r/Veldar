package dev.veldar.shrine;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import dev.veldar.Veldar;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.jspecify.annotations.Nullable;

final class ShrineTrialData extends SavedData {
	record Site(Identifier dimension, BlockPos starter) {
		static final Codec<Site> CODEC = RecordCodecBuilder.create(i -> i.group(
			Identifier.CODEC.fieldOf("dimension").forGetter(Site::dimension),
			BlockPos.CODEC.fieldOf("starter").forGetter(Site::starter)
		).apply(i, Site::new));

		Site(ServerLevel level, BlockPos starter) {
			this(level.dimension().identifier(), starter.immutable());
		}
	}

	record Attempt(UUID boss, long started) {
		static final Codec<Attempt> CODEC = RecordCodecBuilder.create(i -> i.group(
			UUIDUtil.CODEC.fieldOf("boss").forGetter(Attempt::boss),
			Codec.LONG.fieldOf("started").forGetter(Attempt::started)
		).apply(i, Attempt::new));
	}

	record Trial(Site site, BlockPos reward, Optional<Attempt> attempt, Optional<Identifier> imprint, Optional<Identifier> master, boolean keyAwarded) {
		static final Codec<Trial> CODEC = RecordCodecBuilder.create(i -> i.group(
			Site.CODEC.fieldOf("site").forGetter(Trial::site),
			BlockPos.CODEC.fieldOf("reward").forGetter(Trial::reward),
			Attempt.CODEC.optionalFieldOf("attempt").forGetter(Trial::attempt),
			Identifier.CODEC.optionalFieldOf("imprint").forGetter(Trial::imprint),
			Identifier.CODEC.optionalFieldOf("master").forGetter(Trial::master),
			Codec.BOOL.optionalFieldOf("key_awarded", false).forGetter(Trial::keyAwarded)
		).apply(i, Trial::new));
	}

	static final Codec<ShrineTrialData> CODEC = Trial.CODEC.listOf().xmap(ShrineTrialData::new,
		data -> List.copyOf(data.trials.values()));
	private static final SavedDataType<ShrineTrialData> TYPE = new SavedDataType<>(
		Veldar.id("shrine_trials"), () -> new ShrineTrialData(List.of()), CODEC, null);
	private final Map<Site, Trial> trials = new HashMap<>();

	private ShrineTrialData(List<Trial> trials) {
		for (Trial trial : trials) this.trials.put(trial.site(), trial);
	}

	static ShrineTrialData get(ServerLevel level) {
		return level.getServer().getDataStorage().computeIfAbsent(TYPE);
	}

	Optional<Identifier> imprint(Site site) {
		var trial = trials.get(site);
		return trial == null ? Optional.empty() : trial.imprint();
	}

	Optional<Identifier> imprintAt(Site site, BlockPos reward) {
		var trial = trials.get(site);
		return trial != null && trial.reward().equals(reward) && !trial.keyAwarded() ? trial.imprint() : Optional.empty();
	}

	Optional<BlockPos> reward(Site site) {
		var trial = trials.get(site);
		return trial == null ? Optional.empty() : Optional.of(trial.reward());
	}

	Optional<Attempt> attempt(Site site) {
		var trial = trials.get(site);
		return trial == null ? Optional.empty() : trial.attempt();
	}

	void started(Site site, BlockPos reward, UUID boss, long time) {
		started(site, reward, boss, time, master(site).orElse(null));
	}

	Optional<Identifier> master(Site site) {
		var trial = trials.get(site);
		return trial == null ? Optional.empty() : trial.master();
	}

	void started(Site site, BlockPos reward, UUID boss, long time, @Nullable Identifier master) {
		if (imprint(site).isPresent()) return;
		trials.put(site, new Trial(site, reward, Optional.of(new Attempt(boss, time)), Optional.empty(), Optional.ofNullable(master), false));
		setDirty();
	}

	void bindMaster(Site site, Identifier master) {
		var trial = trials.get(site);
		if (trial == null || trial.master().isPresent() || trial.imprint().isPresent()) return;
		trials.put(site, new Trial(site, trial.reward(), trial.attempt(), trial.imprint(), Optional.of(master), trial.keyAwarded()));
		setDirty();
	}

	boolean resolves(Site site, UUID boss, @Nullable Identifier imprint, boolean keyAwarded) {
		if (attempt(site).filter(attempt -> attempt.boss().equals(boss)).isEmpty()) return false;
		var trial = trials.get(site);
		trials.put(site, new Trial(site, trial.reward(), Optional.empty(), Optional.ofNullable(imprint), trial.master(), keyAwarded));
		setDirty();
		return true;
	}
}
