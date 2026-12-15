package dev.veldar.upgrade;

import java.util.List;

public record UpgradeReloadResult(UpgradeTable table, List<String> errors) {
	public UpgradeReloadResult {
		errors = List.copyOf(errors);
	}
}
