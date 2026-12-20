package dev.veldar.power;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;

import dev.veldar.access.AccessService;
import dev.veldar.artifact.Artifacts;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.net.AbilityViewPayload;
import dev.veldar.net.AbilityViewPayload.Action;
import dev.veldar.net.AbilityViewPayload.Artifact;
import dev.veldar.power.PowerPreferences.Choice;

/** Server-side projection and validation for the ability screen. This layer never starts a power. */
public final class AbilityPreferencesService {
	private AbilityPreferencesService() {
	}

	public static AbilityViewPayload request(ServerPlayer player, PowerKey key, Optional<Choice> choice) {
		Loadout loadout = LoadoutService.rebuild(player);
		boolean rejected = false;
		if (key.dispatched()) {
			rejected = player.isSpectator() || !player.isAlive()
				|| (choice.isPresent() && resolve(loadout, key, choice.get()) == null);
			if (!rejected) {
				PowerPreferences next = VeldarAttachments.preferences(player).with(key, choice);
				if (next.choices().isEmpty()) player.removeAttached(VeldarAttachments.POWER_PREFERENCES);
				else player.setAttached(VeldarAttachments.POWER_PREFERENCES, next);
			}
		} else {
			rejected = choice.isPresent();
		}
		List<Artifact> artifacts = new ArrayList<>();
		for (PowerSlot slot : PowerSlot.values()) {
			if (!loadout.instances().containsKey(slot)) continue;
			ItemStack stack = player.getItemBySlot(slot.equipmentSlot());
			if (!AccessService.check(player, stack).granted()) continue;
			List<Action> actions = loadout.entries().stream()
				.filter(entry -> entry.slot() == slot && entry.sounding())
				.map(entry -> new Action(entry.power().id(), entry.key(), assignable(entry),
					entry.power().skill() || entry.grant().conditions().contains(PowerCondition.SNEAKING)))
				.distinct().limit(AbilityViewPayload.MAX_ACTIONS).toList();
			artifacts.add(new Artifact(slot.equipmentSlot(), loadout.instances().get(slot), stack.getHoverName(), actions));
		}
		if (!loadout.instances().containsKey(PowerSlot.MAINHAND)) addHeld(player, EquipmentSlot.MAINHAND, artifacts);
		if (!loadout.instances().containsKey(PowerSlot.OFFHAND)) addHeld(player, EquipmentSlot.OFFHAND, artifacts);
		return new AbilityViewPayload(artifacts, VeldarAttachments.preferences(player), rejected);
	}

	private static void addHeld(ServerPlayer player, EquipmentSlot slot, List<Artifact> artifacts) {
		ItemStack stack = player.getItemBySlot(slot);
		if (!AccessService.canUse(player, stack).granted()) return;
		artifacts.add(new Artifact(slot, Artifacts.data(stack).instance(), stack.getHoverName(), List.of()));
	}

	static @Nullable LoadoutEntry resolve(Loadout loadout, PowerKey key, Choice choice) {
		return loadout.entries(key).stream().filter(entry -> entry.sounding() && assignable(entry) && choice.matches(entry))
			.findFirst().orElse(null);
	}

	private static boolean assignable(LoadoutEntry entry) {
		if (!entry.key().dispatched() || (entry.key() == PowerKey.Z && !entry.slot().isArmor())) return false;
		return switch (entry.power().kind()) {
			case ACTIVE -> PowerEffects.get(entry.power().id()).isPresent();
			case TOGGLE -> !entry.power().skill() || entry.key() == PowerKey.H;
			case PASSIVE -> false;
		};
	}
}
