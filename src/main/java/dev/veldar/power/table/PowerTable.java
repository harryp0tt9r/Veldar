package dev.veldar.power.table;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;
import dev.veldar.power.PowerDef;
import dev.veldar.power.PowerGrant;

/**
 * Every power of the game as data (0.2.1): the definitions, the grants of each master and the shared rules, loaded from
 * data/veldar/veldar/ by PowerTableLoader and synced to clients as a whole. Immutable, so any thread may read it
 * (tooltips are built off the main thread); both maps keep the order of their ids. The server reads the published copy
 * through Powers (PowerTables), the client its own (ClientPowerTable): a single-player game never mixes them. revision
 * counts publishes, 0 for EMPTY.
 */
public record PowerTable(Map<Identifier, PowerDef> defs, Map<Identifier, List<PowerGrant>> masters, PowerRules rules, int revision) {
	public static final PowerTable EMPTY = new PowerTable(Map.of(), Map.of(), PowerRules.DEFAULT, 0);

	// One master's grants in the wire and test form
	private record MasterRow(Identifier master, List<PowerGrant> grants) {
		static final Codec<MasterRow> CODEC = RecordCodecBuilder.create(i -> i.group(
			Identifier.CODEC.fieldOf("master").forGetter(MasterRow::master),
			PowerGrant.CODEC.listOf().fieldOf("grants").forGetter(MasterRow::grants)
		).apply(i, MasterRow::new));
	}

	// Lists, not maps: the order of the ids survives the trip (a compound tag does not keep it)
	public static final Codec<PowerTable> CODEC = RecordCodecBuilder.create(i -> i.group(
		PowerDef.CODEC.listOf().fieldOf("powers").forGetter(table -> List.copyOf(table.defs.values())),
		MasterRow.CODEC.listOf().fieldOf("masters").forGetter(table -> {
			List<MasterRow> rows = new ArrayList<>();
			table.masters.forEach((master, grants) -> rows.add(new MasterRow(master, grants)));
			return rows;
		}),
		PowerRules.CODEC.fieldOf("rules").forGetter(PowerTable::rules),
		Codec.INT.fieldOf("revision").forGetter(PowerTable::revision)
	).apply(i, PowerTable::of));

	// Registry-aware ops, ready for the attribute boosts of 0.2.9 (holders need the registries on the wire); today the table holds none
	public static final StreamCodec<RegistryFriendlyByteBuf, PowerTable> STREAM_CODEC = ByteBufCodecs.fromCodecWithRegistries(CODEC);

	public PowerTable {
		defs = frozen(defs);
		LinkedHashMap<Identifier, List<PowerGrant>> copy = new LinkedHashMap<>();
		masters.forEach((master, grants) -> copy.put(master, List.copyOf(grants)));
		masters = Collections.unmodifiableMap(copy);
	}

	private static PowerTable of(List<PowerDef> defs, List<MasterRow> masters, PowerRules rules, int revision) {
		Map<Identifier, PowerDef> byId = new LinkedHashMap<>();
		for (PowerDef def : defs) byId.put(def.id(), def);
		Map<Identifier, List<PowerGrant>> byMaster = new LinkedHashMap<>();
		for (MasterRow row : masters) byMaster.put(row.master(), row.grants());
		return new PowerTable(byId, byMaster, rules, revision);
	}

	private static <V> Map<Identifier, V> frozen(Map<Identifier, V> map) {
		return Collections.unmodifiableMap(new LinkedHashMap<>(map));
	}

	public Optional<PowerDef> def(Identifier id) {
		return Optional.ofNullable(defs.get(id));
	}

	// The grants of a master id; empty for an id the table has no file for
	public List<PowerGrant> masterGrants(Identifier master) {
		return masters.getOrDefault(master, List.of());
	}

	/**
	 * The grants a stack carries: a master with a known id its file, an unknown id nothing, a player artifact nothing
	 * until its crystals bring grants (0.7). Invalid masters still list their grants; the dispatcher refuses them and the overlay
	 * skips them.
	 */
	public List<PowerGrant> grants(ItemStack stack, @Nullable ArtifactData data) {
		if (data == null) return List.of();
		if (data.master().isPresent()) return masterGrants(data.master().get());
		return List.of();
	}

	public List<PowerGrant> grants(ItemStack stack) {
		return grants(stack, Artifacts.data(stack));
	}

	// Every grant of every master, in table order
	public List<PowerGrant> allGrants() {
		List<PowerGrant> out = new ArrayList<>();
		masters.values().forEach(out::addAll);
		return out;
	}

	// Ids of the powers that have a cooldown in some grant, in table order
	public List<Identifier> withCooldown() {
		List<Identifier> out = new ArrayList<>();
		for (PowerGrant grant : allGrants()) {
			if (grant.hasCooldown() && !out.contains(grant.power())) out.add(grant.power());
		}
		return out;
	}

	public PowerTable withRevision(int revision) {
		return new PowerTable(defs, masters, rules, revision);
	}
}
