package dev.veldar.power;

import java.util.List;
import java.util.Optional;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import dev.veldar.text.Cues;

/**
 * What one key press did (PowerDispatcher): every loadout entry the walk looked at with its outcome, in walk order, and
 * what the player was sent, as sent (with the prefix): the action bar line (for Z the one merged line), the chat
 * lines and the cues the press asked for (each once, whether or not the rate limit let the sound through). Kept in
 * RuntimeState for tests.
 */
public record DispatchReport(PowerKey key, List<Step> steps, Optional<Component> actionBar, List<Component> chat, List<Cues.Cue> cues) {
	public enum Outcome {
		// A condition failed, or the slot no longer holds the entry's instance: the next entry is asked
		SKIPPED,
		// The stack does not answer to the player (a stranger), is a twin, or is not awake enough for the power
		DENIED,
		TWIN,
		STAGE,
		// Toggled, or the effect succeeded (the cooldown started)
		FIRED,
		// The power is silent in combat and the player's combat clock runs (0.2.3); no cooldown, no Ether
		SILENCED,
		// The effect's precheck or apply refused; no cooldown
		REFUSED,
		ON_COOLDOWN,
		// Ready, but the player holds less Ether than the price (0.2.2); nothing is taken, no cooldown
		NO_MANA,
		// A work power would leave less Ether than the remainder rule keeps for an event or a reaction (0.2.2)
		REMAINDER
	}

	public record Step(Identifier power, PowerSlot slot, Outcome outcome) {
	}

	public DispatchReport {
		steps = List.copyOf(steps);
		chat = List.copyOf(chat);
		cues = List.copyOf(cues);
	}

	// The powers that fired, in walk order
	public List<Identifier> fired() {
		return steps.stream().filter(s -> s.outcome() == Outcome.FIRED).map(Step::power).toList();
	}

	// The outcome of the power's step, if the walk reached it
	public Optional<Outcome> outcome(Identifier power) {
		return steps.stream().filter(s -> s.power().equals(power)).map(Step::outcome).findFirst();
	}

	// The action bar line as the server renders it (a keybind argument shows as its mapping id there)
	public String line() {
		return actionBar.map(Component::getString).orElse("");
	}
}
