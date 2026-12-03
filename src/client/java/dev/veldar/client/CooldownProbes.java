package dev.veldar.client;

import java.util.HashMap;
import java.util.Map;

import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemCooldowns;
import net.minecraft.world.item.ItemStack;

import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.power.PowerGrant;
import dev.veldar.power.Powers;

/**
 * The cooldown overlay of a stack that carries powers (§5.5). Power cooldowns run on groups no stack owns
 * (veldar:power/<path>), so vanilla never draws them; GuiGraphicsExtractorMixin asks here instead and the stack shows
 * the largest of its own group and its cooling powers. Twins (by the registry view) and blank masters show only what
 * vanilla shows. Render thread only: the probes are built lazily there, one per power.
 */
public final class CooldownProbes {
	private static final Map<Identifier, ItemStack> PROBES = new HashMap<>();

	private CooldownProbes() {
	}

	// A stack in the power's cooldown group
	public static ItemStack of(Identifier power) {
		return PROBES.computeIfAbsent(power, CooldownService::probe);
	}

	public static float percent(ItemCooldowns cooldowns, ItemStack stack, float partialTick, float vanilla) {
		ArtifactData data = Artifacts.data(stack);
		if (data == null || ClientMasterView.status(data) instanceof ClientMasterView.Twin) return vanilla;
		float percent = vanilla;
		for (PowerGrant grant : Powers.grants(stack, data)) {
			if (grant.hasCooldown()) percent = Math.max(percent, cooldowns.getCooldownPercent(of(grant.power()), partialTick));
		}
		return percent;
	}
}
