package dev.veldar.master;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.equipment.EquipmentAsset;
import net.minecraft.world.item.equipment.EquipmentAssets;

import dev.veldar.artifact.ArtifactGroup;
import dev.veldar.memory.MemoryDef;

/**
 * One of the 10 «вещи мастеров»: its registered item (id = item id, name = the item's lang key), enchantments and
 * memory. The slot is not a field (it comes from the item); power grants live in the power files
 * (data/veldar/veldar/master_powers, 0.2.1). descLines is the number of description lines veldar.master.<path>.desc.1..n
 * (0.2.1: one «Ступень N: <name>» line per stage; the full descriptions come in 0.2.14). name is the Russian name as commands take and
 * suggest it (the lang file shows the same name; the table cannot wait for a language to load).
 */
public record MasterDef(Identifier id, String legacyId, String name, List<String> aliases, Item item, ArtifactGroup group,
		Map<ResourceKey<Enchantment>, Integer> enchantments, MemoryDef memory, int maxStage, int descLines) {
	// Lang keys of the X and Z key mappings, the arguments of description()
	public static final String KEY_X = "key.veldar.ability";
	public static final String KEY_Z = "key.veldar.armor_ability";

	public MasterDef {
		aliases = List.copyOf(aliases);
		enchantments = Collections.unmodifiableMap(new LinkedHashMap<>(enchantments));
	}

	public String path() {
		return id.getPath();
	}

	// The name: the item's translation key item.veldar.<path>
	public String nameKey() {
		return item.getDescriptionId();
	}

	// Prefix of the master's own texts (description lines); memory keys are built by MemoryRules
	public String textKey() {
		return "veldar.master." + path();
	}

	public List<String> descKeys() {
		List<String> keys = new ArrayList<>(descLines);
		for (int n = 1; n <= descLines; n++) keys.add(textKey() + ".desc." + n);
		return keys;
	}

	/**
	 * The description lines, fresh components on every call (tooltips are built off the client thread too). Every line
	 * gets the same arguments: %1$s and %2$s the X and Z keys (their key mappings arrive in 0.1.10), %3$s to %6$s the
	 * effect levels I, II, III and XV, so the lang file needs no Latin numerals. I to III are vanilla's level texts;
	 * vanilla has them only up to X, so XV is always the literal fallback.
	 * keyName turns a mapping's lang key into its argument: Component::keybind on the client thread, since resolving a
	 * registered mapping calls into SDL; Component::translatable (the mapping's name) on any other thread.
	 */
	public List<Component> description(Function<String, Component> keyName) {
		List<Component> lines = new ArrayList<>(descLines);
		for (String key : descKeys()) {
			lines.add(Component.translatable(key, keyName.apply(KEY_X), keyName.apply(KEY_Z),
				level(1, "I"), level(2, "II"), level(3, "III"), level(15, "XV")));
		}
		return lines;
	}

	private static Component level(int level, String fallback) {
		return Component.translatableWithFallback("enchantment.level." + level, fallback);
	}

	// Item model of the stage. 0.1: the item's default model (its id) for every stage; 0.4 sleeping looks change only this
	// and asset()
	public Identifier model(int stage) {
		return id;
	}

	// Equipment asset of the stage, only for the four armor pieces; 0.1: the item's default asset veldar:<path>
	public Optional<ResourceKey<EquipmentAsset>> asset(int stage) {
		return group == ArtifactGroup.ARMOR ? Optional.of(ResourceKey.create(EquipmentAssets.ROOT_ID, id)) : Optional.empty();
	}
}
