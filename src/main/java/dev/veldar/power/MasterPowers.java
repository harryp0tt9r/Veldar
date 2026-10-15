package dev.veldar.power;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.resources.Identifier;

import dev.veldar.Veldar;

/**
 * The MASTER grants of 0.1 (design §5.1): cooldowns from Skript, stage gates per concept v1 (stage 1 «очнулась» wakes
 * the core power, stage 2 «узнала руку» the pair power, A49). Armor X priorities keep the Skript order: Прыть, then
 * Ночное зрение, then Поступь бури. Plain data, safe to build in static init and to read from any thread.
 */
public final class MasterPowers {
	private static final Map<Identifier, List<PowerGrant>> TABLE;

	static {
		Map<Identifier, List<PowerGrant>> t = new LinkedHashMap<>();
		master(t, "iron_heart",
			grant("stone_skin", PowerKey.Z, 1800, 10, 2),
			grant("last_stand", PowerKey.NONE, 0, 0, 1));
		master(t, "night_hag",
			grant("gaze", PowerKey.Z, 1200, 20, 2),
			grant("night_sight", PowerKey.X, 0, 20, 1, PowerCondition.EMPTY_MAIN_HAND),
			grant("unseen", PowerKey.NONE, 0, 0, 1));
		master(t, "storm_petrel",
			grant("dash", PowerKey.Z, 400, 30, 2),
			grant("storm_stride", PowerKey.X, 0, 30, 1));
		master(t, "starfall",
			grant("swift_step", PowerKey.X, 800, 10, 2, PowerCondition.EMPTY_MAIN_HAND, PowerCondition.LOOKING_AT_BLOCK),
			grant("soft_landing", PowerKey.NONE, 0, 0, 1));
		master(t, "dry_wind",
			grant("withering", PowerKey.NONE, 0, 0, 1),
			grant("third_strike", PowerKey.NONE, 0, 0, 2));
		master(t, "snake_tongue",
			grant("mark", PowerKey.NONE, 0, 0, 1),
			grant("volley", PowerKey.X, 600, 10, 2));
		master(t, "great_serpent",
			grant("second_ore", PowerKey.NONE, 0, 0, 1),
			grant("frenzy", PowerKey.X, 2400, 10, 2));
		master(t, "windfall",
			grant("trophy", PowerKey.NONE, 0, 0, 1),
			grant("fell", PowerKey.X, 200, 10, 2));
		master(t, "earth_rumble",
			grant("wide_dig", PowerKey.NONE, 0, 0, 1),
			grant("knack", PowerKey.NONE, 0, 0, 1),
			grant("rumble", PowerKey.X, 100, 10, 2));
		// «Прислушаться» has no key yet (pool idea: H, Q12)
		master(t, "lodestar",
			grant("hearth_path", PowerKey.X, 3600, 10, 1),
			grant("listen", PowerKey.NONE, 0, 20, 2));
		TABLE = Collections.unmodifiableMap(t);
	}

	private MasterPowers() {
	}

	private static void master(Map<Identifier, List<PowerGrant>> table, String path, PowerGrant... grants) {
		table.put(Veldar.id(path), List.of(grants));
	}

	private static PowerGrant grant(String power, PowerKey key, int cooldown, int priority, int minStage, PowerCondition... conditions) {
		return new PowerGrant(Veldar.id(power), GrantSource.MASTER, key, priority, List.of(conditions), minStage, cooldown, Map.of());
	}

	// The grants of a master id; empty for an id the table does not know
	public static List<PowerGrant> of(Identifier master) {
		return TABLE.getOrDefault(master, List.of());
	}

	public static Map<Identifier, List<PowerGrant>> all() {
		return TABLE;
	}

	// Every grant of the table, in table order
	public static List<PowerGrant> grants() {
		List<PowerGrant> out = new ArrayList<>();
		TABLE.values().forEach(out::addAll);
		return out;
	}
}
