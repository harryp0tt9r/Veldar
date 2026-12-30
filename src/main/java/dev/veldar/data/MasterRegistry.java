package dev.veldar.data;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Grant;
import dev.veldar.artifact.OpalData;
import dev.veldar.master.MasterDef;
import dev.veldar.master.MasterService;
import dev.veldar.master.Masters;

/**
 * World data veldar:masters (<world>/data/veldar/masters.dat): master id and issuance UUID -> progress and access. The
 * truth for masters; stacks carry a snapshot that Reconciler brings up to date when touched. An id the table does not
 * know is kept, logged and written back unchanged. Server thread only.
 */
public final class MasterRegistry extends SavedData {
	public static final int FORMAT = 3;
	// «очнулась»: an issued master answers with its stage 1 power; the higher stages come from the Горнило (0.3), and
	// /veldar give names a higher one for tests (0.2.1, GORNILO_UPGRADE: the give command sets stage 1)
	public static final int ISSUED_STAGE = 1;
	// «очнулась»: after an owner change the master has to recognise the new hand again (A47)
	public static final int OWNER_CHANGE_STAGE = 1;

	public record Lost(Identifier master, UUID instance) {
		static final Codec<Lost> CODEC = RecordCodecBuilder.create(i -> i.group(
			Identifier.CODEC.fieldOf("master").forGetter(Lost::master),
			UUIDUtil.CODEC.fieldOf("instance").forGetter(Lost::instance)
		).apply(i, Lost::new));
	}

	public static final Codec<MasterRegistry> CODEC = RecordCodecBuilder.create(i -> i.group(
		// Always written (a default would be left out); read as 1 when absent
		Codec.INT.optionalFieldOf("v").forGetter(r -> Optional.of(FORMAT)),
		Codec.unboundedMap(Identifier.CODEC, MasterEntry.CODEC).optionalFieldOf("masters", Map.of()).forGetter(r -> r.entries),
		Codec.unboundedMap(Identifier.CODEC, MasterEntry.CODEC.listOf()).optionalFieldOf("additional", Map.of())
			.forGetter(r -> r.additional),
		Lost.CODEC.listOf().optionalFieldOf("lost", List.of()).forGetter(r -> List.copyOf(r.lost))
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
	private Map<Identifier, List<MasterEntry>> additional = Map.of();
	private final Set<Lost> lost = new LinkedHashSet<>();

	public record Instance(Identifier master, MasterEntry entry) {
	}
	// Set by get(server); a registry built by hand (tests) broadcasts nothing
	private @Nullable MinecraftServer server;

	public MasterRegistry() {
	}

	private MasterRegistry(Optional<Integer> format, Map<Identifier, MasterEntry> decoded,
			Map<Identifier, List<MasterEntry>> additional, List<Lost> lost) {
		this.lost.addAll(lost);
		boolean legacy = format.orElse(1) < FORMAT;
		Map<Identifier, MasterEntry> primary = new LinkedHashMap<>();
		decoded.forEach((id, entry) -> primary.put(id, legacy ? entry.migrateOpal(id) : entry));
		this.entries = ordered(primary);
		Map<Identifier, List<MasterEntry>> groups = new LinkedHashMap<>();
		additional.forEach((id, group) -> groups.put(id, group.stream()
			.map(entry -> legacy ? entry.migrateOpal(id) : entry)
			.sorted(Comparator.comparing(MasterEntry::instance)).toList()));
		this.additional = ordered(groups);
		if (legacy) setDirty();
		for (Identifier id : java.util.stream.Stream.concat(entries.keySet().stream(), additional.keySet().stream()).distinct().toList()) {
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

	public @Nullable MasterEntry entry(Identifier id, UUID instance) {
		MasterEntry primary = entry(id);
		if (primary != null && primary.instance().equals(instance)) return primary;
		for (MasterEntry candidate : additional.getOrDefault(id, List.of())) {
			if (candidate.instance().equals(instance)) return candidate;
		}
		return null;
	}

	public Map<Identifier, List<MasterEntry>> additionalEntries() {
		return additional;
	}

	public List<MasterEntry> instances(Identifier id) {
		MasterEntry primary = entry(id);
		List<MasterEntry> extras = additional.getOrDefault(id, List.of());
		if (primary == null) return extras;
		List<MasterEntry> out = new ArrayList<>(extras.size() + 1);
		out.add(primary);
		out.addAll(extras);
		return List.copyOf(out);
	}

	public List<Instance> instances() {
		List<Instance> out = new ArrayList<>();
		entries.forEach((id, entry) -> out.add(new Instance(id, entry)));
		additional.forEach((id, group) -> group.forEach(entry -> out.add(new Instance(id, entry))));
		return List.copyOf(out);
	}

	public List<Identifier> ownedBy(UUID player) {
		return instances().stream().filter(i -> i.entry().isOwner(player)).map(Instance::master).distinct().toList();
	}

	public List<Identifier> mastersOf(UUID player) {
		return instances().stream().filter(i -> i.entry().grants(player)).map(Instance::master).distinct().toList();
	}

	public MasterEntry issueAdditional(Identifier id, Grant owner, UUID instance, long tick, int stage) {
		return issueAdditional(id, owner, instance, tick, stage, OpalData.CLEAN.charged());
	}

	public MasterEntry issueAdditional(Identifier id, Grant owner, UUID instance, long tick, int stage, OpalData opal) {
		if (entry(id, instance) != null) throw new IllegalArgumentException("Already issued " + id + " " + instance);
		MasterEntry entry = new MasterEntry(instance, Optional.of(owner), List.of(), stage, stage, Set.of(), 1, tick,
			Optional.empty(), Optional.of(opal));
		putAdditional(id, entry);
		changed();
		return entry;
	}

	public @Nullable MasterEntry transfer(Identifier id, UUID instance, UUID from, Grant to) {
		MasterEntry e = entry(id, instance);
		if (e == null || !e.isOwner(from) || from.equals(to.id()) || isLost(id, instance)) return null;
		List<Grant> allowed = e.allowed().stream().filter(g -> !g.id().equals(from) && !g.id().equals(to.id())).toList();
		MasterEntry next = new MasterEntry(instance, Optional.of(to), allowed, e.stage(), e.peak(), e.tuning(),
			e.revision() + 1, e.issuedTick(), Optional.of(to), e.opal());
		putInstance(id, next);
		changed();
		return next;
	}

	/**
	 * Records the issue of a stack for owner at the issued stage. The revision continues from the earlier entry.
	 */
	public MasterEntry issue(Identifier id, Grant owner, UUID instance, long tick) {
		return issue(id, owner, instance, tick, ISSUED_STAGE);
	}

	// As issue, at the given stage (the give command's stage argument)
	public MasterEntry issue(Identifier id, Grant owner, UUID instance, long tick, int stage) {
		return issue(id, owner, instance, tick, stage, OpalData.CLEAN.charged());
	}

	public MasterEntry issue(Identifier id, Grant owner, UUID instance, long tick, int stage, OpalData opal) {
		MasterEntry entry = new MasterEntry(instance, Optional.of(owner), List.of(), stage, stage, Set.of(), nextRevision(id),
			tick, Optional.empty(), Optional.of(opal));
		put(id, entry);
		changed();
		return entry;
	}

	// Recovery of an unissued master: the given instance becomes the genuine one; refused when the id has an entry
	public boolean adopt(Identifier id, UUID instance, Grant owner, int stage, long tick) {
		if (entries.containsKey(id) || entry(id, instance) != null) return false;
		put(id, new MasterEntry(instance, Optional.of(owner), List.of(), stage, nextRevision(id), tick, Optional.empty()));
		changed();
		return true;
	}

	/**
	 * Replaces the owner; the old owner is not added to the allowed list, and the new one leaves it. The stage drops to
	 * «очнулась» at most (A47); memory stays, since this is an admin tool and not the forge rite.
	 */
	public Change setOwner(Identifier id, Grant owner) {
		MasterEntry primary = entry(id);
		return primary == null ? Change.NO_ENTRY : setOwner(id, primary.instance(), owner);
	}

	public Change setOwner(Identifier id, UUID instance, Grant owner) {
		MasterEntry e = entry(id, instance);
		if (e == null) return Change.NO_ENTRY;
		if (e.isOwner(owner.id())) return Change.UNCHANGED;
		List<Grant> allowed = new ArrayList<>(e.allowed());
		allowed.removeIf(g -> g.id().equals(owner.id()));
		MasterEntry next = new MasterEntry(e.instance(), Optional.of(owner), allowed, Math.min(e.stage(), OWNER_CHANGE_STAGE), e.peak(),
			e.tuning(), e.revision() + 1, e.issuedTick(), e.lastHolder(), e.opal());
		putInstance(id, next);
		changed();
		return Change.CHANGED;
	}

	// The stage as given; MasterService checks it against the master's maximum
	public Change setStage(Identifier id, int stage) {
		MasterEntry primary = entry(id);
		return primary == null ? Change.NO_ENTRY : setStage(id, primary.instance(), stage);
	}

	public Change setStage(Identifier id, UUID instance, int stage) {
		MasterEntry e = entry(id, instance);
		if (e == null) return Change.NO_ENTRY;
		if (e.stage() == stage) return Change.UNCHANGED;
		putInstance(id, e.withStage(stage, e.revision() + 1));
		changed();
		return Change.CHANGED;
	}

	public Change addTuning(Identifier id, Identifier tuning) {
		MasterEntry primary = entry(id);
		return primary == null ? Change.NO_ENTRY : addTuning(id, primary.instance(), tuning);
	}

	public Change addTuning(Identifier id, UUID instance, Identifier tuning) {
		MasterEntry e = entry(id, instance);
		if (e == null) return Change.NO_ENTRY;
		var type = OpalData.typeOfMaster(id);
		if (e.opal().isEmpty() || type.isEmpty() || !e.opal().orElseThrow().fits(type.orElseThrow())) return Change.OUT_OF_RANGE;
		if (e.tuning().contains(tuning)) return Change.UNCHANGED;
		OpalData next = e.opal().orElseThrow().withTuning(type.orElseThrow(), tuning);
		return changeOpal(id, e, Optional.of(next)) ? Change.CHANGED : Change.UNCHANGED;
	}

	public Set<Lost> lostInstances() {
		return Collections.unmodifiableSet(lost);
	}

	public boolean isLost(Identifier master, UUID instance) {
		return lost.contains(new Lost(master, instance));
	}

	/** Records the confirmed destruction of the original and clears its installed Opal. */
	public boolean markLost(Identifier master, UUID instance) {
		MasterEntry live = entry(master, instance);
		if (live == null || !lost.add(new Lost(master, instance))) return false;
		putInstance(master, live.withOpal(Optional.empty(), live.revision() + 1));
		changed();
		return true;
	}

	/** Compare the live issuance before changing its socket. Called only after checking the recipient of the result. */
	public boolean changeOpal(Identifier id, MasterEntry expected, Optional<OpalData> next) {
		MasterEntry live = entry(id, expected.instance());
		if (live == null || live.revision() != expected.revision() || live.opal().equals(next) || isLost(id, live.instance())) return false;
		putInstance(id, live.withOpal(next, live.revision() + 1));
		changed();
		return true;
	}

	// Idempotent; refreshes the name of a player already allowed; the owner needs no entry
	public Change allow(Identifier id, Grant who) {
		MasterEntry primary = entry(id);
		return primary == null ? Change.NO_ENTRY : allow(id, primary.instance(), who);
	}

	public Change allow(Identifier id, UUID instance, Grant who) {
		MasterEntry e = entry(id, instance);
		if (e == null) return Change.NO_ENTRY;
		if (e.isOwner(who.id()) || e.allowed().contains(who)) return Change.UNCHANGED;
		List<Grant> allowed = new ArrayList<>(e.allowed());
		boolean renamed = allowed.removeIf(g -> g.id().equals(who.id()));
		if (!renamed && allowed.size() >= ArtifactData.MAX_ALLOWED) return Change.FULL;
		allowed.add(who);
		putInstance(id, e.withAllowed(allowed, e.revision() + 1));
		changed();
		return Change.CHANGED;
	}

	// Takes the player off the allowed list and away from ownership (the Skript rule of 12.10)
	public Change deny(Identifier id, UUID who) {
		MasterEntry primary = entry(id);
		return primary == null ? Change.NO_ENTRY : deny(id, primary.instance(), who);
	}

	public Change deny(Identifier id, UUID instance, UUID who) {
		MasterEntry e = entry(id, instance);
		if (e == null) return Change.NO_ENTRY;
		if (!e.grants(who)) return Change.UNCHANGED;
		List<Grant> allowed = new ArrayList<>(e.allowed());
		allowed.removeIf(g -> g.id().equals(who));
		Optional<Grant> owner = e.isOwner(who) ? Optional.empty() : e.owner();
		putInstance(id, new MasterEntry(e.instance(), owner, allowed, e.stage(), e.peak(), e.tuning(), e.revision() + 1, e.issuedTick(), e.lastHolder(), e.opal()));
		changed();
		return Change.CHANGED;
	}

	// Who held an issued stack of this master last: no revision, no broadcast, dirty only when it changes
	public boolean noteHolder(Identifier id, Grant holder) {
		MasterEntry primary = entry(id);
		return primary == null ? false : noteHolder(id, primary.instance(), holder);
	}

	public boolean noteHolder(Identifier id, UUID instance, Grant holder) {
		MasterEntry e = entry(id, instance);
		if (e == null || e.lastHolder().equals(Optional.of(holder))) return false;
		putInstance(id, e.withLastHolder(holder));
		setDirty();
		return true;
	}

	// A player joined under this name: every grant of the UUID shows it. Names are display only, so no revision bump
	public boolean refreshNames(UUID player, String name) {
		boolean refreshed = false;
		for (Instance instance : instances()) {
			MasterEntry fresh = instance.entry().withRefreshedName(player, name);
			if (fresh != instance.entry()) {
				putInstance(instance.master(), fresh);
				refreshed = true;
			}
		}
		if (!refreshed) return false;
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

	// Test cleanup removes a specific additional issuance without touching the primary.
	public void discardAdditional(Identifier id, UUID instance) {
		List<MasterEntry> next = additional.getOrDefault(id, List.of()).stream()
			.filter(e -> !e.instance().equals(instance)).toList();
		if (next.size() == additional.getOrDefault(id, List.of()).size()) return;
		Map<Identifier, List<MasterEntry>> groups = new LinkedHashMap<>(additional);
		if (next.isEmpty()) groups.remove(id);
		else groups.put(id, next);
		additional = ordered(groups);
		changed();
	}

	private void putInstance(Identifier id, MasterEntry entry) {
		MasterEntry primary = entry(id);
		if (primary != null && primary.instance().equals(entry.instance())) put(id, entry);
		else putAdditional(id, entry);
	}

	private void putAdditional(Identifier id, MasterEntry entry) {
		Map<Identifier, List<MasterEntry>> groups = new LinkedHashMap<>(additional);
		List<MasterEntry> next = new ArrayList<>(additional.getOrDefault(id, List.of()));
		next.removeIf(e -> e.instance().equals(entry.instance()));
		next.add(entry);
		next.sort(Comparator.comparing(MasterEntry::instance));
		groups.put(id, List.copyOf(next));
		additional = ordered(groups);
	}

	// Saved, and the view of every client and every loadout follows
	private void changed() {
		setDirty();
		if (server != null) MasterService.registryChanged(server, this);
	}

	private static <T> Map<Identifier, T> ordered(Map<Identifier, T> in) {
		Map<Identifier, T> out = new LinkedHashMap<>();
		for (MasterDef def : Masters.all()) {
			T e = in.get(def.id());
			if (e != null) out.put(def.id(), e);
		}
		in.keySet().stream()
			.filter(id -> !out.containsKey(id))
			.sorted(Comparator.comparing(Identifier::toString))
			.forEach(id -> out.put(id, in.get(id)));
		return Collections.unmodifiableMap(out);
	}
}
