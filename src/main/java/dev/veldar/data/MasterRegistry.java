package dev.veldar.data;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Grant;
import dev.veldar.master.MasterDef;
import dev.veldar.master.MasterService;
import dev.veldar.master.Masters;

/**
 * World data veldar:masters (<world>/data/veldar/masters.dat): master id -> the genuine instance and its access. The
 * truth for masters; stacks carry a snapshot that Reconciler brings up to date when touched. An id the table does not
 * know is kept, logged and written back unchanged. Server thread only.
 */
public final class MasterRegistry extends SavedData {
	public static final int FORMAT = 1;
	// «очнулась»: an issued master answers with its stage 1 power; the higher stages come from the Горнило (0.3), and
	// /veldar give names a higher one for tests (0.2.1, GORNILO_UPGRADE: the give command sets stage 1)
	public static final int ISSUED_STAGE = 1;
	// «очнулась»: after an owner change the master has to recognise the new hand again (A47)
	public static final int OWNER_CHANGE_STAGE = 1;

	public static final Codec<MasterRegistry> CODEC = RecordCodecBuilder.create(i -> i.group(
		// Always written (a default would be left out); read as 1 when absent
		Codec.INT.optionalFieldOf("v").forGetter(r -> Optional.of(FORMAT)),
		Codec.unboundedMap(Identifier.CODEC, MasterEntry.CODEC).optionalFieldOf("masters", Map.of()).forGetter(r -> r.entries)
	).apply(i, MasterRegistry::new));

	public static final SavedDataType<MasterRegistry> TYPE = new SavedDataType<>(Veldar.id("masters"), MasterRegistry::new, CODEC, null);

	public enum Change {
		CHANGED,
		UNCHANGED,
		NO_ENTRY,
		// The allowed list holds 16 players at most
		FULL,
		// A stage beyond the master's maximum (MasterService)
		OUT_OF_RANGE
	}

	// Masters order first, then unknown ids sorted; replaced as a whole on every change
	private Map<Identifier, MasterEntry> entries = Map.of();
	// Set by get(server); a registry built by hand (tests) broadcasts nothing
	private @Nullable MinecraftServer server;

	public MasterRegistry() {
	}

	private MasterRegistry(Optional<Integer> format, Map<Identifier, MasterEntry> decoded) {
		this.entries = ordered(decoded);
		for (Identifier id : entries.keySet()) {
			if (Masters.byId(id).isEmpty()) Veldar.LOGGER.warn("[Veldar] в реестре мастеров неизвестный id {}: запись сохранена как есть", id);
		}
	}

	public static MasterRegistry get(MinecraftServer server) {
		MasterRegistry registry = server.getDataStorage().computeIfAbsent(TYPE);
		registry.server = server;
		return registry;
	}

	public @Nullable MasterEntry entry(Identifier id) {
		return entries.get(id);
	}

	public Map<Identifier, MasterEntry> entries() {
		return Collections.unmodifiableMap(entries);
	}

	// Masters this player owns (the 0.4 «одна на игрока» rule, the give warning)
	public List<Identifier> ownedBy(UUID player) {
		List<Identifier> out = new ArrayList<>();
		entries.forEach((id, e) -> {
			if (e.isOwner(player)) out.add(id);
		});
		return out;
	}

	// Masters this player may use: owned or allowed (/veldar access)
	public List<Identifier> mastersOf(UUID player) {
		List<Identifier> out = new ArrayList<>();
		entries.forEach((id, e) -> {
			if (e.grants(player)) out.add(id);
		});
		return out;
	}

	/**
	 * Makes instance the genuine one for owner at the issued stage, replacing any earlier entry (that instance becomes a
	 * twin). The revision continues from the earlier entry, so a reissue never repeats one.
	 */
	public MasterEntry issue(Identifier id, Grant owner, UUID instance, long tick) {
		return issue(id, owner, instance, tick, ISSUED_STAGE);
	}

	// As issue, at the given stage (the give command's stage argument)
	public MasterEntry issue(Identifier id, Grant owner, UUID instance, long tick, int stage) {
		MasterEntry entry = new MasterEntry(instance, Optional.of(owner), List.of(), stage, nextRevision(id), tick, Optional.empty());
		put(id, entry);
		changed();
		return entry;
	}

	// Recovery of an unissued master: the given instance becomes the genuine one; refused when the id has an entry
	public boolean adopt(Identifier id, UUID instance, Grant owner, int stage, long tick) {
		if (entries.containsKey(id)) return false;
		put(id, new MasterEntry(instance, Optional.of(owner), List.of(), stage, nextRevision(id), tick, Optional.empty()));
		changed();
		return true;
	}

	/**
	 * Replaces the owner; the old owner is not added to the allowed list, and the new one leaves it. The stage drops to
	 * «очнулась» at most (A47); memory stays, since this is an admin tool and not the forge rite.
	 */
	public Change setOwner(Identifier id, Grant owner) {
		MasterEntry e = entries.get(id);
		if (e == null) return Change.NO_ENTRY;
		if (e.isOwner(owner.id())) return Change.UNCHANGED;
		List<Grant> allowed = new ArrayList<>(e.allowed());
		allowed.removeIf(g -> g.id().equals(owner.id()));
		MasterEntry next = new MasterEntry(e.instance(), Optional.of(owner), allowed, Math.min(e.stage(), OWNER_CHANGE_STAGE), e.peak(),
			e.tuning(), e.revision() + 1, e.issuedTick(), e.lastHolder());
		put(id, next);
		changed();
		return Change.CHANGED;
	}

	// The stage as given; MasterService checks it against the master's maximum
	public Change setStage(Identifier id, int stage) {
		MasterEntry e = entries.get(id);
		if (e == null) return Change.NO_ENTRY;
		if (e.stage() == stage) return Change.UNCHANGED;
		put(id, e.withStage(stage, e.revision() + 1));
		changed();
		return Change.CHANGED;
	}

	public Change addTuning(Identifier id, Identifier tuning) {
		MasterEntry e = entries.get(id);
		if (e == null) return Change.NO_ENTRY;
		if (e.tuning().contains(tuning)) return Change.UNCHANGED;
		Set<Identifier> next = new java.util.TreeSet<>(java.util.Comparator.comparing(Identifier::toString));
		next.addAll(e.tuning());
		next.add(tuning);
		put(id, e.withTuning(next, e.revision() + 1));
		changed();
		return Change.CHANGED;
	}

	// Idempotent; refreshes the name of a player already allowed; the owner needs no entry
	public Change allow(Identifier id, Grant who) {
		MasterEntry e = entries.get(id);
		if (e == null) return Change.NO_ENTRY;
		if (e.isOwner(who.id()) || e.allowed().contains(who)) return Change.UNCHANGED;
		List<Grant> allowed = new ArrayList<>(e.allowed());
		boolean renamed = allowed.removeIf(g -> g.id().equals(who.id()));
		if (!renamed && allowed.size() >= ArtifactData.MAX_ALLOWED) return Change.FULL;
		allowed.add(who);
		put(id, e.withAllowed(allowed, e.revision() + 1));
		changed();
		return Change.CHANGED;
	}

	// Takes the player off the allowed list and away from ownership (the Skript rule of 12.10)
	public Change deny(Identifier id, UUID who) {
		MasterEntry e = entries.get(id);
		if (e == null) return Change.NO_ENTRY;
		if (!e.grants(who)) return Change.UNCHANGED;
		List<Grant> allowed = new ArrayList<>(e.allowed());
		allowed.removeIf(g -> g.id().equals(who));
		Optional<Grant> owner = e.isOwner(who) ? Optional.empty() : e.owner();
		put(id, new MasterEntry(e.instance(), owner, allowed, e.stage(), e.peak(), e.tuning(), e.revision() + 1, e.issuedTick(), e.lastHolder()));
		changed();
		return Change.CHANGED;
	}

	// Who held the genuine instance last: no revision, no broadcast, dirty only when it changes
	public boolean noteHolder(Identifier id, Grant holder) {
		MasterEntry e = entries.get(id);
		if (e == null || e.lastHolder().equals(Optional.of(holder))) return false;
		put(id, e.withLastHolder(holder));
		setDirty();
		return true;
	}

	// A player joined under this name: every grant of the UUID shows it. Names are display only, so no revision bump
	public boolean refreshNames(UUID player, String name) {
		boolean changed = false;
		Map<Identifier, MasterEntry> next = new LinkedHashMap<>(entries);
		for (Map.Entry<Identifier, MasterEntry> e : next.entrySet()) {
			MasterEntry fresh = e.getValue().withRefreshedName(player, name);
			if (fresh != e.getValue()) {
				e.setValue(fresh);
				changed = true;
			}
		}
		if (!changed) return false;
		entries = Collections.unmodifiableMap(next);
		changed();
		return true;
	}

	// Tests and recovery only, never reachable from a command: puts the entry back as it was, or removes it (null)
	public void restore(Identifier id, @Nullable MasterEntry entry) {
		Map<Identifier, MasterEntry> next = new LinkedHashMap<>(entries);
		if (entry == null) {
			next.remove(id);
		} else {
			next.put(id, entry);
		}
		entries = ordered(next);
		changed();
	}

	private int nextRevision(Identifier id) {
		MasterEntry previous = entries.get(id);
		return previous == null ? 1 : previous.revision() + 1;
	}

	private void put(Identifier id, MasterEntry entry) {
		Map<Identifier, MasterEntry> next = new LinkedHashMap<>(entries);
		next.put(id, entry);
		entries = ordered(next);
	}

	// Saved, and the view of every client and every loadout follows
	private void changed() {
		setDirty();
		if (server != null) MasterService.registryChanged(server, this);
	}

	private static Map<Identifier, MasterEntry> ordered(Map<Identifier, MasterEntry> in) {
		Map<Identifier, MasterEntry> out = new LinkedHashMap<>();
		for (MasterDef def : Masters.all()) {
			MasterEntry e = in.get(def.id());
			if (e != null) out.put(def.id(), e);
		}
		in.keySet().stream()
			.filter(id -> !out.containsKey(id))
			.sorted(Comparator.comparing(Identifier::toString))
			.forEach(id -> out.put(id, in.get(id)));
		return Collections.unmodifiableMap(out);
	}
}
