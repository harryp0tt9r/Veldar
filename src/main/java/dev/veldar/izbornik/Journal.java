package dev.veldar.izbornik;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import dev.veldar.crystal.CrystalKind;
import dev.veldar.item.VeldarItems;

/** Shared by the book and server bookmark validator. Loaded after item registration. */
public final class Journal {
	public static final int MEMORY = 4;
	public static final int SIGN_TRACE = 112;
	public static final int ENCOUNTER = 114;
	public static final int MASTER_FORGE = 115;
	private static final Map<Integer, Entry> ENTRIES = new LinkedHashMap<>();
	private static final Map<Integer, List<Entry>> VARIANTS = new LinkedHashMap<>();
	private static final int FIRST_SAMPLE_BIT = Integer.numberOfTrailingZeros(Knowledge.CRYSTAL);
	private static final Item[] SAMPLES = {
		CrystalKind.ROCK_CRYSTAL.shard(),
		CrystalKind.MORION.shard(), CrystalKind.AMBER.shard(), CrystalKind.JACINTH.shard(),
		CrystalKind.SERPENTINE.shard(), VeldarItems.CRYSTAL_POWDER, VeldarItems.VELADIUM_INGOT, VeldarItems.CRUCIBLE
	};

	static {
		var pages = new ArrayList<Entry>();
		pages.add(new Entry(MEMORY, 1, Items.MAP, text("memory.detail"), List.of(text("memory.story")), List.of(SIGN_TRACE), 0, -1));
		pages.addAll(CraftEntries.create());
		pages.addAll(RiteEntries.create());
		pages.add(trace(110, Items.WRITABLE_BOOK, -1, 111, SIGN_TRACE, 113, MEMORY));
		pages.add(trace(111, Items.IRON_SWORD, 110, 110, SIGN_TRACE));
		pages.add(trace(SIGN_TRACE, Items.SHIELD, 111, MEMORY, 111, 113));
		pages.add(trace(113, CrystalKind.ROCK_CRYSTAL.shard(), 110, 11, 110, SIGN_TRACE, ENCOUNTER));
		pages.add(trace(ENCOUNTER, Items.SPYGLASS, 113, 113, SIGN_TRACE));
		pages.add(new Entry(MASTER_FORGE, 0, VeldarItems.MASTER_MOLD, text("forge.title"),
			List.of(text("forge.imprint"), text("forge.blank"), text("forge.hilt"), text("forge.opal"), text("forge.rite")),
			List.of(8, 10, 25, 35, 50), 0, -1));

		var families = new LinkedHashMap<Integer, List<Entry>>();
		var ids = new HashSet<Integer>();
		for (Entry page : pages) {
			int id = page.id();
			if (id < 0 || id > Knowledge.LAST_BOOKMARK || id == BookMenu.BEGIN_CLOSE || !ids.add(id)) {
				throw new IllegalStateException("Invalid journal id " + id);
			}
			families.computeIfAbsent(canonical(id), ignored -> new ArrayList<>()).add(page);
		}
		var related = new LinkedHashMap<Integer, Set<Integer>>();
		for (int id : families.keySet()) related.put(id, new LinkedHashSet<>());
		for (Entry page : pages) {
			int id = canonical(page.id());
			for (int link : page.links()) connect(related, id, canonical(link));
		}
		for (int id : families.keySet()) {
			for (int parent : parents(id)) connect(related, id, parent);
		}

		for (var family : families.entrySet()) {
			int id = family.getKey();
			List<Entry> variants = family.getValue();
			Entry first = variants.getFirst();
			if (first.id() != id) throw new IllegalStateException("Missing journal node " + id);
			boolean grouped = variants.size() > 1;
			Component title = grouped ? text("group." + id + ".title") : first.title();
			List<Component> lines = grouped ? List.of(text("group." + id + ".body")) : first.lines();
			int parent = parents(id).isEmpty() ? -1 : parents(id).getFirst();
			var node = new Entry(id, first.branch(), first.icon(), title, lines, List.copyOf(related.get(id)),
				first.requires(), parent, grouped ? List.of() : first.diagrams());
			ENTRIES.put(id, node);
			VARIANTS.put(id, grouped ? List.copyOf(variants) : List.of(node));
		}

		var visited = new HashSet<Integer>();
		var path = new LinkedHashSet<Integer>();
		for (int id : ENTRIES.keySet()) checkParents(id, path, visited);
	}

	private Journal() {}

	private static Entry trace(int id, Item icon, int parent, Integer... links) {
		return new Entry(id, 4, icon, text("trace." + id), List.of(text("trace." + id + ".body")), List.of(links), 0, parent);
	}

	private static void connect(Map<Integer, Set<Integer>> related, int id, int target) {
		if (id == target) return;
		Set<Integer> back = related.get(target);
		if (back == null) throw new IllegalStateException("Missing journal link " + id + " -> " + target);
		related.get(id).add(target);
		back.add(id);
	}

	private static void checkParents(int id, Set<Integer> path, Set<Integer> visited) {
		if (visited.contains(id)) return;
		if (!path.add(id)) throw new IllegalStateException("Research loop " + path + " -> " + id);
		for (int parent : parents(id)) checkParents(parent, path, visited);
		path.remove(id);
		visited.add(id);
	}

	public static int canonical(int id) {
		return switch (id) {
			case 3 -> 11;
			case 22, 23, 24 -> 21;
			case 26, 27, 28, 29 -> 25;
			case 31, 32, 33, 34 -> 30;
			case 61, 62, 63, 64, 65, 66, 67, 68, 69 -> 60;
			case 71, 72, 73 -> 70;
			case 75 -> 74;
			case 77, 78, 79, 80, 81, 82, 83 -> 76;
			default -> id;
		};
	}

	/** Technological and story prerequisites shown on the atlas. */
	public static List<Integer> parents(int id) {
		return switch (canonical(id)) {
			case 7 -> List.of(6);
			case 9 -> List.of(7, 8);
			case 10, 21, 37 -> List.of(9);
			case 16 -> List.of(6);
			case 18 -> List.of(17);
			case 19 -> List.of(11);
			case 20 -> List.of(13);
			case 25 -> List.of(11, 12, 13, 14, 15, 6, 18);
			case 30 -> List.of(6, 9);
			case 36 -> List.of(25, 35);
			case 50 -> List.of(10);
			case MASTER_FORGE -> List.of(10, 36, 50);
			case 51, 74 -> List.of(50);
			case 53, 56, 57 -> List.of(52);
			case 54 -> List.of(53, 30, 9);
			case 55 -> List.of(54, 9);
			case 58 -> List.of(55, 37);
			case 60 -> List.of(51, 9);
			case 70 -> List.of(60, 74);
			case 76 -> List.of(60);
			case 111, 113 -> List.of(110);
			case SIGN_TRACE -> List.of(111);
			case ENCOUNTER -> List.of(113);
			default -> List.of();
		};
	}

	public static Entry get(int id) {
		return Objects.requireNonNull(ENTRIES.get(canonical(id)), () -> "Missing journal id " + id);
	}

	public static List<Entry> variants(int id) {
		return Objects.requireNonNull(VARIANTS.get(canonical(id)), () -> "Missing journal id " + id);
	}

	public static boolean bookmarkable(int id) {
		return id != MEMORY && ENTRIES.containsKey(canonical(id));
	}

	public static List<Entry> entries() {
		return List.copyOf(ENTRIES.values());
	}

	/** Samples required to read this article, independent of its position on the atlas. */
	public static int requirements(int id) {
		return get(id).requires();
	}

	public static boolean unlocked(int id, int samples, boolean sign, boolean sensitive) {
		if (id == MEMORY || id == SIGN_TRACE) return sign;
		if (id == ENCOUNTER) return sensitive;
		return (requirements(id) & ~samples) == 0;
	}

	static List<Component> hints(int id, int samples) {
		if (id == MEMORY || id == SIGN_TRACE) return List.of(text("memory.hint"));
		List<Component> hints = new ArrayList<>();
		hints.add(text("study"));
		int missing = requirements(id) & ~samples;
		for (int bits = missing; bits != 0; bits &= bits - 1) {
			int index = Integer.numberOfTrailingZeros(bits) - FIRST_SAMPLE_BIT;
			hints.add(SAMPLES[index].getDefaultInstance().getHoverName());
		}
		return hints;
	}

	private static Component text(String key) {
		return Component.translatable("menu.veldar.izbornik." + key);
	}
}
