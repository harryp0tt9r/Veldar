package dev.veldar.power;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;
import dev.veldar.power.table.PowerTables;

/**
 * The power definitions and which grants a stack carries, read from the table the server published (0.2.1: JSON files,
 * PowerTableLoader). This is the server's view: code that runs on the client reads ClientPowerTable instead, so a
 * single-player game never mixes the two copies. Callers on the server keep the 0.1 names.
 */
public final class Powers {
	private Powers() {
	}

	public static Optional<PowerDef> def(Identifier id) {
		return PowerTables.server().def(id);
	}

	// In table order (by id)
	public static Collection<PowerDef> all() {
		return PowerTables.server().defs().values();
	}

	// The grants of a master id; empty for an id the table has no file for
	public static List<PowerGrant> masterGrants(Identifier master) {
		return PowerTables.server().masterGrants(master);
	}

	/**
	 * The grants a stack carries: a master with a known id its file, an unknown id nothing, a player artifact nothing
	 * until its crystals bring grants (0.7). Invalid masters still list their grants; the dispatcher refuses them and the overlay
	 * skips them.
	 */
	public static List<PowerGrant> grants(ItemStack stack, @Nullable ArtifactData data) {
		return PowerTables.server().grants(stack, data);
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
		return PowerTables.server().withCooldown();
	}
}
