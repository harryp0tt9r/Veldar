package dev.veldar.artifact;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import io.netty.buffer.ByteBuf;

import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.server.players.NameAndId;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.util.Mth;

/**
 * Identity and ownership of one artifact instance (component veldar:artifact).
 * Masters: the world registry is the truth and this is a snapshot. Player artifacts: this is the truth.
 */
public record ArtifactData(int schema, UUID instance, Optional<Identifier> master, int stage,
		List<Socket> sockets, Optional<Grant> owner, List<Grant> allowed, int accessRevision, int season,
		List<Identifier> upgrades) {
	public static final int MAX_SCHEMA = 255, MAX_STAGE = 15, MAX_SOCKETS = 4, MAX_ALLOWED = 16, MAX_SEASON = 255;

	public static final Codec<ArtifactData> CODEC = RecordCodecBuilder.create(i -> i.group(
		Codec.intRange(1, MAX_SCHEMA).fieldOf("v").forGetter(ArtifactData::schema),
		UUIDUtil.CODEC.fieldOf("id").forGetter(ArtifactData::instance),
		Identifier.CODEC.optionalFieldOf("master").forGetter(ArtifactData::master),
		Codec.intRange(0, MAX_STAGE).optionalFieldOf("stage", 0).forGetter(ArtifactData::stage),
		Codec.list(Socket.CODEC, 0, MAX_SOCKETS).optionalFieldOf("sockets", List.of()).forGetter(ArtifactData::sockets),
		Grant.CODEC.optionalFieldOf("owner").forGetter(ArtifactData::owner),
		Codec.list(Grant.CODEC, 0, MAX_ALLOWED).optionalFieldOf("allowed", List.of()).forGetter(ArtifactData::allowed),
		ExtraCodecs.NON_NEGATIVE_INT.optionalFieldOf("rev", 0).forGetter(ArtifactData::accessRevision),
		Codec.intRange(1, MAX_SEASON).optionalFieldOf("season", 1).forGetter(ArtifactData::season),
		Identifier.CODEC.listOf().optionalFieldOf("upgrades", List.of()).forGetter(ArtifactData::upgrades)
	).apply(i, ArtifactData::new));

	public static final StreamCodec<ByteBuf, ArtifactData> STREAM_CODEC = StreamCodec.composite(
		ByteBufCodecs.VAR_INT, ArtifactData::schema,
		UUIDUtil.STREAM_CODEC, ArtifactData::instance,
		ByteBufCodecs.optional(Identifier.STREAM_CODEC), ArtifactData::master,
		ByteBufCodecs.VAR_INT, ArtifactData::stage,
		Socket.STREAM_CODEC.apply(ByteBufCodecs.list(MAX_SOCKETS)), ArtifactData::sockets,
		ByteBufCodecs.optional(Grant.STREAM_CODEC), ArtifactData::owner,
		Grant.STREAM_CODEC.apply(ByteBufCodecs.list(MAX_ALLOWED)), ArtifactData::allowed,
		ByteBufCodecs.VAR_INT, ArtifactData::accessRevision,
		ByteBufCodecs.VAR_INT, ArtifactData::season,
		Identifier.STREAM_CODEC.apply(ByteBufCodecs.list()), ArtifactData::upgrades,
		ArtifactData::new);

	// The stream codec reads raw VarInts from creative clients: clamp so the value always encodes back to NBT
	public ArtifactData {
		schema = Mth.clamp(schema, 1, MAX_SCHEMA);
		stage = Mth.clamp(stage, 0, MAX_STAGE);
		accessRevision = Math.max(0, accessRevision);
		season = Mth.clamp(season, 1, MAX_SEASON);
		sockets = List.copyOf(sockets);
		allowed = List.copyOf(allowed);
		upgrades = schema == 1 ? List.of() : upgrades.stream().distinct()
			.sorted(Comparator.comparing(Identifier::toString)).toList();
	}

	// The v1 Java constructor is still used by the factory and callers with no upgrades.
	public ArtifactData(int schema, UUID instance, Optional<Identifier> master, int stage,
			List<Socket> sockets, Optional<Grant> owner, List<Grant> allowed, int accessRevision, int season) {
		this(schema, instance, master, stage, sockets, owner, allowed, accessRevision, season, List.of());
	}

	public ArtifactData withUpgrades(List<Identifier> upgrades) {
		return new ArtifactData(schema, instance, master, stage, sockets, owner, allowed, accessRevision, season, upgrades);
	}

	public boolean isMaster() {
		return master.isPresent();
	}

	// Creative tabs in older versions minted stage-2 display stacks with an empty, revision-zero snapshot.
	public boolean isLegacyMasterPreview() {
		return isMaster() && stage == 2 && accessRevision == 0 && owner.isEmpty() && allowed.isEmpty() && sockets.isEmpty();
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

	// Masters: owner, allowed, stage and revision copied from the registry entry
	public ArtifactData withRegistry(Optional<Grant> owner, List<Grant> allowed, int stage, int revision) {
		return new ArtifactData(schema, instance, master, stage, sockets, owner, allowed, revision, season, upgrades);
	}

	// Player artifacts: the component itself is the truth
	public ArtifactData withAccess(Optional<Grant> owner, List<Grant> allowed, int revision) {
		return new ArtifactData(schema, instance, master, stage, sockets, owner, allowed, revision, season, upgrades);
	}

	public ArtifactData withSockets(List<Socket> sockets) {
		return new ArtifactData(schema, instance, master, stage, sockets, owner, allowed, accessRevision, season, upgrades);
	}

	public ArtifactData withStage(int stage) {
		return new ArtifactData(schema, instance, master, stage, sockets, owner, allowed, accessRevision, season, upgrades);
	}

	public ArtifactData withSchema(int schema) {
		return new ArtifactData(schema, instance, master, stage, sockets, owner, allowed, accessRevision, season, upgrades);
	}

	// Rewrites the display name of every owner/allowed entry with this UUID; returns this when nothing changes
	public ArtifactData withRefreshedName(NameAndId who) {
		Grant fresh = Grant.of(who);
		boolean changed = false;
		Optional<Grant> newOwner = owner;
		if (owner.isPresent() && owner.get().id().equals(fresh.id()) && !owner.get().name().equals(fresh.name())) {
			newOwner = Optional.of(fresh);
			changed = true;
		}
		List<Grant> newAllowed = new ArrayList<>(allowed.size());
		for (Grant g : allowed) {
			if (g.id().equals(fresh.id()) && !g.name().equals(fresh.name())) {
				newAllowed.add(fresh);
				changed = true;
			} else {
				newAllowed.add(g);
			}
		}
		return changed ? new ArtifactData(schema, instance, master, stage, sockets, newOwner, newAllowed, accessRevision, season, upgrades) : this;
	}

	public static String stageKey(int stage) {
		return "veldar.stage." + stage;
	}
}
