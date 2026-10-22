package dev.veldar.data;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.UUIDUtil;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.util.Mth;

import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Grant;

/**
 * The world's truth about one master: the genuine instance, who owns it, who is allowed, its stage and the revision
 * that every change raises (the stack snapshot follows it). lastHolder is who held it last, for admins.
 */
public record MasterEntry(UUID instance, Optional<Grant> owner, List<Grant> allowed, int stage, int revision,
		long issuedTick, Optional<Grant> lastHolder) {
	public static final Codec<MasterEntry> CODEC = RecordCodecBuilder.create(i -> i.group(
		UUIDUtil.CODEC.fieldOf("instance").forGetter(MasterEntry::instance),
		Grant.CODEC.optionalFieldOf("owner").forGetter(MasterEntry::owner),
		Codec.list(Grant.CODEC, 0, ArtifactData.MAX_ALLOWED).optionalFieldOf("allowed", List.of()).forGetter(MasterEntry::allowed),
		Codec.intRange(0, ArtifactData.MAX_STAGE).optionalFieldOf("stage", 0).forGetter(MasterEntry::stage),
		ExtraCodecs.NON_NEGATIVE_INT.optionalFieldOf("rev", 0).forGetter(MasterEntry::revision),
		Codec.LONG.optionalFieldOf("issued", 0L).forGetter(MasterEntry::issuedTick),
		Grant.CODEC.optionalFieldOf("last_holder").forGetter(MasterEntry::lastHolder)
	).apply(i, MasterEntry::new));

	public MasterEntry {
		allowed = List.copyOf(allowed);
		stage = Mth.clamp(stage, 0, ArtifactData.MAX_STAGE);
		revision = Math.max(0, revision);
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
		return new MasterEntry(instance, owner, allowed, stage, revision, issuedTick, lastHolder);
	}

	public MasterEntry withAllowed(List<Grant> allowed, int revision) {
		return new MasterEntry(instance, owner, allowed, stage, revision, issuedTick, lastHolder);
	}

	public MasterEntry withStage(int stage, int revision) {
		return new MasterEntry(instance, owner, allowed, stage, revision, issuedTick, lastHolder);
	}

	public MasterEntry withLastHolder(Grant holder) {
		return new MasterEntry(instance, owner, allowed, stage, revision, issuedTick, Optional.of(holder));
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
		return changed ? new MasterEntry(instance, newOwner, newAllowed, stage, revision, issuedTick, newHolder) : this;
	}
}
