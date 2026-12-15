package dev.veldar.test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import net.minecraft.resources.Identifier;

import dev.veldar.power.GrantSource;
import dev.veldar.power.PowerGrant;
import dev.veldar.power.PowerKey;
import dev.veldar.upgrade.UpgradeStep;
import dev.veldar.upgrade.UpgradeTable;

final class UpgradeTestUtil {
	private UpgradeTestUtil() {
	}

	static PowerGrant grant(String power, String marker) {
		return new PowerGrant(TestUtil.id(power), GrantSource.MASTER, PowerKey.NONE, 0, List.of(), 0, 0, Map.of(marker, 1.0F));
	}

	static UpgradeStep stage(Identifier master, int stage, float shared, PowerGrant... grants) {
		return new UpgradeStep(master, Optional.of(stage), Optional.empty(), 0, List.of(grants), Map.of("shared", shared));
	}

	static UpgradeStep tuning(Identifier master, String tuning, int required, float shared, PowerGrant... grants) {
		return new UpgradeStep(master, Optional.empty(), Optional.of(Identifier.parse(tuning)), required, List.of(grants), Map.of("shared", shared));
	}

	static UpgradeTable table(UpgradeStep... steps) {
		Map<Identifier, List<UpgradeStep>> stages = new java.util.LinkedHashMap<>();
		Map<Identifier, List<UpgradeStep>> tuning = new java.util.LinkedHashMap<>();
		for (UpgradeStep step : steps) {
			(step.stage().isPresent() ? stages : tuning).computeIfAbsent(step.master(), ignored -> new java.util.ArrayList<>()).add(step);
		}
		return new UpgradeTable(stages, tuning, 1);
	}
}
