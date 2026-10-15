package dev.veldar.power;

import java.util.Optional;

/**
 * What an effect answered. PROCEED: a precheck lets the press go on to the cooldown check and apply. SUCCESS: the
 * effect happened and the cooldown starts. REFUSED: nothing happened (no tree, no Hearth...) and no cooldown starts.
 */
public record EffectResult(Status status, Optional<Notice> notice) {
	public enum Status {
		PROCEED,
		SUCCESS,
		REFUSED
	}

	public static final EffectResult PROCEED = new EffectResult(Status.PROCEED, Optional.empty());

	public static EffectResult success(Notice notice) {
		return new EffectResult(Status.SUCCESS, Optional.of(notice));
	}

	public static EffectResult success() {
		return new EffectResult(Status.SUCCESS, Optional.empty());
	}

	public static EffectResult refused(Notice notice) {
		return new EffectResult(Status.REFUSED, Optional.of(notice));
	}

	public boolean succeeded() {
		return status == Status.SUCCESS;
	}
}
