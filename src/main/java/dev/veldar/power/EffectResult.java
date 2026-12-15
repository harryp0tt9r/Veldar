package dev.veldar.power;

import java.util.Optional;

/**
 * What an effect answered. PROCEED: a precheck lets the press go on to the cooldown check and apply. SUCCESS: the
 * effect happened and the cooldown starts. REFUSED: nothing happened (no tree, no Hearth...) and no cooldown starts.
 * PENDING (0.2.13): the effect started something that ends later, a channel (ChannelService), and took its price
 * itself; the press counts as fired and the cooldown is not started: the channel starts it when it completes.
 */
public record EffectResult(Status status, Optional<Notice> notice) {
	public enum Status {
		PROCEED,
		SUCCESS,
		REFUSED,
		PENDING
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

	public static EffectResult refused() {
		return new EffectResult(Status.REFUSED, Optional.empty());
	}

	public static EffectResult pending(Notice notice) {
		return new EffectResult(Status.PENDING, Optional.of(notice));
	}

	public static EffectResult pending() {
		return new EffectResult(Status.PENDING, Optional.empty());
	}

	public boolean succeeded() {
		return status == Status.SUCCESS;
	}

	public boolean isPending() {
		return status == Status.PENDING;
	}
}
