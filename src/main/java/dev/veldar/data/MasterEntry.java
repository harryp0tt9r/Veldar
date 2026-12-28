package dev.veldar.data;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.util.Mth;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Grant;
import dev.veldar.artifact.OpalData;

/**
 * The world's truth about one master: the genuine instance, who owns it, who is allowed, its stage and the revision
 * that every change raises (the stack snapshot follows it). lastHolder is who held it last, for admins.
 */
public record MasterEntry(UUID instance, Optional<Grant> owner, List<Grant> allowed, int stage, int peak, Set<Identifier> tuning,
		int revision, long issuedTick, Optional<Grant> lastHolder, Optional<OpalData> opal) {
	private static final Codec<Set<Identifier>> TUNING_CODEC = Identifier.CODEC.listOf().xmap(MasterEntry::sortedTuning, List::copyOf);

	private static final Codec<MasterEntry> FULL_CODEC = RecordCodecBuilder.<Raw>create(i -> i.group(
		UUIDUtil.CODEC.fieldOf("instance").forGetter(Raw::instance),
		Grant.CODEC.optionalFieldOf("owner").forGetter(Raw::owner),
		Codec.list(Grant.CODEC, 0, ArtifactData.MAX_ALLOWED).optionalFieldOf("allowed", List.of()).forGetter(Raw::allowed),
		Codec.intRange(0, ArtifactData.MAX_STAGE).optionalFieldOf("stage", 0).forGetter(Raw::stage),
		Codec.intRange(0, ArtifactData.MAX_STAGE).optionalFieldOf("peak").forGetter(Raw::peak),
		TUNING_CODEC.optionalFieldOf("tuning", Set.of()).forGetter(Raw::tuning),
		ExtraCodecs.NON_NEGATIVE_INT.optionalFieldOf("rev", 0).forGetter(Raw::revision),
		Codec.LONG.optionalFieldOf("issued", 0L).forGetter(Raw::issuedTick),
		Grant.CODEC.optionalFieldOf("last_holder").forGetter(Raw::lastHolder),
		OpalData.CODEC.optionalFieldOf("opal").forGetter(Raw::opal)
	).apply(i, Raw::new)).xmap(Raw::entry, Raw::new);

	public static final Codec<MasterEntry> CODEC = FULL_CODEC;

	public MasterEntry {
		allowed = List.copyOf(allowed);
		stage = Mth.clamp(stage, 0, ArtifactData.MAX_STAGE);
		if (peak < stage) {
			Veldar.LOGGER.warn("[Veldar] восстановлена запись мастера {}: peak {} < stage {}", instance, peak, stage);
			peak = stage;
		}
		peak = Mth.clamp(peak, stage, ArtifactData.MAX_STAGE);
		tuning = sortedTuning(opal.isPresent() ? opal.orElseThrow().tuning() : tuning);
		revision = Math.max(0, revision);
	}

	// The pre-0.3.2 Java API: a new entry has reached exactly its current stage and has no tuning.
	public MasterEntry(UUID instance, Optional<Grant> owner, List<Grant> allowed, int stage, int revision, long issuedTick,
			Optional<Grant> lastHolder) {
		this(instance, owner, allowed, stage, stage, Set.of(), revision, issuedTick, lastHolder, Optional.of(OpalData.CLEAN.charged()));
	}

	public MasterEntry(UUID instance, Optional<Grant> owner, List<Grant> allowed, int stage, int peak,
			Set<Identifier> tuning, int revision, long issuedTick, Optional<Grant> lastHolder) {
		this(instance, owner, allowed, stage, peak, tuning, revision, issuedTick, lastHolder,
			Optional.empty());
	}

	public boolean isOwner(UUID player) {
		return owner.isPresent() && owner.get().id().equals(player);
	}

	public boolean isAllowed(UUID player) {
		for (Grant g : allowed) {
			if (g.id().equals(player)) return true;
		}
		return false;
	}

	// Owner or allowed: who the genuine instance answers to
	public boolean grants(UUID player) {
		return isOwner(player) || isAllowed(player);
	}

	public MasterEntry withOwner(Optional<Grant> owner, int stage, int revision) {
		return new MasterEntry(instance, owner, allowed, stage, peak, tuning, revision, issuedTick, lastHolder, opal);
	}

	public MasterEntry withAllowed(List<Grant> allowed, int revision) {
		return new MasterEntry(instance, owner, allowed, stage, peak, tuning, revision, issuedTick, lastHolder, opal);
	}

	public MasterEntry withStage(int stage, int revision) {
		return new MasterEntry(instance, owner, allowed, stage, Math.max(peak, stage), tuning, revision, issuedTick, lastHolder, opal);
	}

	public MasterEntry withOpal(Optional<OpalData> opal, int revision) {
		return new MasterEntry(instance, owner, allowed, stage, peak, Set.of(), revision, issuedTick, lastHolder, opal);
	}

	MasterEntry migrateOpal(Identifier master) {
		if (opal.isPresent()) return this;
		var type = OpalData.typeOfMaster(master);
		if (type.isEmpty()) return this;
		var migrated = new OpalData(tuning.isEmpty() ? Optional.empty() : type, List.copyOf(tuning), OpalData.FULL, Optional.empty());
		return withOpal(Optional.of(migrated), revision);
	}

	public MasterEntry withLastHolder(Grant holder) {
		return new MasterEntry(instance, owner, allowed, stage, peak, tuning, revision, issuedTick, Optional.of(holder), opal);
	}

	// Rewrites the display name of every grant with this UUID; returns this when nothing changes
	public MasterEntry withRefreshedName(UUID id, String name) {
		Grant fresh = new Grant(id, name);
		boolean changed = false;
		Optional<Grant> newOwner = owner;
		if (owner.isPresent() && owner.get().id().equals(id) && !owner.get().name().equals(fresh.name())) {
			newOwner = Optional.of(fresh);
			changed = true;
		}
		List<Grant> newAllowed = new ArrayList<>(allowed.size());
		for (Grant g : allowed) {
			boolean stale = g.id().equals(id) && !g.name().equals(fresh.name());
			newAllowed.add(stale ? fresh : g);
			changed |= stale;
		}
		Optional<Grant> newHolder = lastHolder;
		if (lastHolder.isPresent() && lastHolder.get().id().equals(id) && !lastHolder.get().name().equals(fresh.name())) {
			newHolder = Optional.of(fresh);
			changed = true;
		}
		return changed ? new MasterEntry(instance, newOwner, newAllowed, stage, peak, tuning, revision, issuedTick, newHolder, opal) : this;
	}

	private static Set<Identifier> sortedTuning(Iterable<Identifier> ids) {
		List<Identifier> sorted = new ArrayList<>();
		ids.forEach(sorted::add);
		sorted.sort(Comparator.comparing(Identifier::toString));
		return java.util.Collections.unmodifiableSet(new LinkedHashSet<>(sorted));
	}

	private record Raw(UUID instance, Optional<Grant> owner, List<Grant> allowed, int stage, Optional<Integer> peak,
			Set<Identifier> tuning, int revision, long issuedTick, Optional<Grant> lastHolder, Optional<OpalData> opal) {
		private Raw(MasterEntry entry) {
			this(entry.instance(), entry.owner(), entry.allowed(), entry.stage(), Optional.of(entry.peak()), entry.opal().isPresent() ? Set.of() : entry.tuning(),
				entry.revision(), entry.issuedTick(), entry.lastHolder(), entry.opal());
		}

		private MasterEntry entry() {
			return new MasterEntry(instance, owner, allowed, stage, peak.orElse(stage), tuning, revision, issuedTick, lastHolder, opal);
		}
	}
}
