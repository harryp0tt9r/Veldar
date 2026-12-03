package dev.veldar.power;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;

/**
 * The power definitions and which grants a stack carries. Built in common code (the client overlay reads the grants
 * too) from immutable data, so any thread may read it. 0.2 moves both tables to JSON, synced to clients (R13).
 */
public final class Powers {
	private static final Map<Identifier, PowerDef> DEFS;

	static {
		Map<Identifier, PowerDef> d = new LinkedHashMap<>();
		def(d, "stone_skin", PowerKind.ACTIVE);
		def(d, "last_stand", PowerKind.PASSIVE);
		def(d, "gaze", PowerKind.ACTIVE);
		def(d, "night_sight", PowerKind.TOGGLE);
		def(d, "unseen", PowerKind.PASSIVE);
		def(d, "dash", PowerKind.ACTIVE);
		def(d, "storm_stride", PowerKind.TOGGLE);
		def(d, "swift_step", PowerKind.ACTIVE);
		def(d, "soft_landing", PowerKind.PASSIVE);
		def(d, "withering", PowerKind.PASSIVE);
		def(d, "third_strike", PowerKind.PASSIVE);
		def(d, "mark", PowerKind.PASSIVE);
		def(d, "volley", PowerKind.ACTIVE);
		def(d, "second_ore", PowerKind.PASSIVE);
		def(d, "frenzy", PowerKind.ACTIVE);
		def(d, "trophy", PowerKind.PASSIVE);
		def(d, "fell", PowerKind.ACTIVE);
		def(d, "wide_dig", PowerKind.PASSIVE);
		// Гул Земли's held Haste III + Speed I (Skript TLS:128-133)
		def(d, "knack", PowerKind.PASSIVE);
		def(d, "rumble", PowerKind.ACTIVE);
		def(d, "hearth_path", PowerKind.ACTIVE);
		def(d, "listen", PowerKind.ACTIVE);
		DEFS = Collections.unmodifiableMap(d);
	}

	private Powers() {
	}

	private static void def(Map<Identifier, PowerDef> defs, String path, PowerKind kind) {
		defs.put(Veldar.id(path), new PowerDef(Veldar.id(path), kind, Map.of()));
	}

	// Checks that every grant of the table names a defined power; a mistake here fails the start, not a key press
	public static void init() {
		for (PowerGrant grant : MasterPowers.grants()) {
			if (!DEFS.containsKey(grant.power())) throw new IllegalStateException("grant of an undefined power " + grant.power());
		}
	}

	public static Optional<PowerDef> def(Identifier id) {
		return Optional.ofNullable(DEFS.get(id));
	}

	// In definition order
	public static Collection<PowerDef> all() {
		return DEFS.values();
	}

	/**
	 * The grants a stack carries: a master with a known id its table row, an unknown id nothing, a player artifact
	 * nothing in 0.1 (0.5: fusions and crystal passives from its sockets). Twins still list their grants; the
	 * dispatcher refuses them and the overlay skips them.
	 */
	public static List<PowerGrant> grants(ItemStack stack, @Nullable ArtifactData data) {
		if (data == null) return List.of();
		if (data.master().isPresent()) return MasterPowers.of(data.master().get());
		return List.of();
	}

	public static List<PowerGrant> grants(ItemStack stack) {
		return grants(stack, Artifacts.data(stack));
	}

	// The stack's grant of this power, if it carries one
	public static Optional<PowerGrant> grant(ItemStack stack, Identifier power) {
		for (PowerGrant grant : grants(stack)) {
			if (grant.power().equals(power)) return Optional.of(grant);
		}
		return Optional.empty();
	}

	// Ids of the powers that have a cooldown in some grant
	public static List<Identifier> withCooldown() {
		List<Identifier> out = new ArrayList<>();
		for (PowerGrant grant : MasterPowers.grants()) {
			if (grant.hasCooldown() && !out.contains(grant.power())) out.add(grant.power());
		}
		return out;
	}
}
