package dev.veldar.power.table;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import net.minecraft.resources.Identifier;

import dev.veldar.power.GrantSource;
import dev.veldar.power.ManaClass;
import dev.veldar.power.PowerDef;
import dev.veldar.power.PowerGrant;
import dev.veldar.power.PowerKind;

/**
 * Checks what the files said before it is published, and never throws (the 0.1 check threw at startup, which would
 * crash a /reload): a bad row is dropped or kept with a line in the problem list, and the rest of the table stands.
 * Problems at ERROR level are counted in the admin notice; WARN ones are only logged.
 * <ul>
 * <li>a grant naming an unknown power, or a source other than MASTER in a master file: dropped, ERROR;</li>
 * <li>a master file for an id the code does not know: kept (a data-defined master later), WARN;</li>
 * <li>a master the code knows with no file: no grants, ERROR;</li>
 * <li>an ACTIVE power with no code effect: it answers with the stub, WARN (one line for all of them);</li>
 * <li>a grant of the drop class (drip) whose power names no drip numbers: it pays nothing, ERROR; a power with drip numbers
 * that a grant of another class carries and none of the drop class: they are never read, WARN (a power no grant names at all
 * is parked, no line);</li>
 * <li>default_on: false on a power that is not a TOGGLE: only toggles read it, WARN.</li>
 * </ul>
 */
public final class PowerTableValidator {
	public enum Level {
		WARN,
		ERROR
	}

	public record Problem(Level level, String message) {
	}

	public record Result(PowerTable table, List<Problem> problems) {
		public Result {
			problems = List.copyOf(problems);
		}

		public int errors() {
			return (int) problems.stream().filter(p -> p.level() == Level.ERROR).count();
		}

		public int warnings() {
			return (int) problems.stream().filter(p -> p.level() == Level.WARN).count();
		}
	}

	private PowerTableValidator() {
	}

	/**
	 * Builds the table from parsed files. knownMasters are the ids the code has an item for, hasCodeEffect says whether an
	 * ACTIVE power has real behaviour in code. The revision of the result is 0: the publisher numbers it.
	 */
	public static Result validate(Map<Identifier, PowerDef> defs, Map<Identifier, List<PowerGrant>> masters, PowerRules rules,
			Set<Identifier> knownMasters, Predicate<Identifier> hasCodeEffect) {
		List<Problem> problems = new ArrayList<>();
		Map<Identifier, List<PowerGrant>> checked = new LinkedHashMap<>();
		masters.forEach((master, grants) -> {
			List<PowerGrant> kept = new ArrayList<>();
			for (PowerGrant grant : grants) {
				if (grant.source() != GrantSource.MASTER) {
					problems.add(new Problem(Level.ERROR, "мастер " + master + ": сила " + grant.power() + " с источником "
						+ grant.source().getSerializedName() + " (здесь допустим только master), строка отброшена"));
				} else if (!defs.containsKey(grant.power())) {
					problems.add(new Problem(Level.ERROR, "мастер " + master + ": нет силы " + grant.power() + ", строка отброшена"));
				} else {
					kept.add(grant);
				}
			}
			if (!knownMasters.contains(master)) {
				problems.add(new Problem(Level.WARN, "файл мастера " + master + ": такого мастера нет в коде, файл оставлен"));
			}
			checked.put(master, kept);
		});
		for (Identifier known : knownMasters) {
			if (!masters.containsKey(known)) {
				problems.add(new Problem(Level.ERROR, "у мастера " + known + " нет файла сил, сил не будет"));
			}
		}
		Set<Identifier> dripGranted = new HashSet<>();
		Set<Identifier> granted = new HashSet<>();
		for (List<PowerGrant> grants : checked.values()) {
			for (PowerGrant grant : grants) {
				granted.add(grant.power());
				if (grant.manaClass().orElse(null) != ManaClass.DRIP) continue;
				dripGranted.add(grant.power());
				if (defs.get(grant.power()).drip().isEmpty()) {
					problems.add(new Problem(Level.ERROR, "сила " + grant.power() + ": класс drip без чисел drip в файле силы, капли не будут платиться"));
				}
			}
		}
		for (PowerDef def : defs.values()) {
			// A power that no grant names at all is parked (wide_dig, 0.2.14): its numbers wait for a grant, no line
			if (!def.drip().isEmpty() && granted.contains(def.id()) && !dripGranted.contains(def.id())) {
				problems.add(new Problem(Level.WARN, "сила " + def.id() + ": числа drip есть, а выдачи класса drip нет, числа не читаются"));
			}
		}
		for (PowerDef def : defs.values()) {
			if (!def.defaultOn() && def.kind() != PowerKind.TOGGLE) {
				problems.add(new Problem(Level.WARN, "сила " + def.id() + ": default_on: false задан не у тумблера, значение не читается"));
			}
		}
		List<String> stubs = new ArrayList<>();
		for (PowerDef def : defs.values()) {
			if (def.kind() == PowerKind.ACTIVE && !hasCodeEffect.test(def.id())) stubs.add(def.id().toString());
		}
		if (!stubs.isEmpty()) {
			problems.add(new Problem(Level.WARN, "активные силы без действия в коде отвечают заглушкой (" + stubs.size() + "): "
				+ String.join(", ", stubs)));
		}
		return new Result(new PowerTable(defs, checked, rules, 0), problems);
	}
}
