package dev.veldar.channel;

import java.util.List;

/**
 * Texts of the channel and of «К огню» (0.2.13): every one is a translatable key of the mod's lang file, sent as an action
 * bar line with the prefix «[Наследие]» (Notice). The combat silence and the access and stage refusals reuse the texts of
 * the dispatcher (Texts.SILENT_IN_COMBAT, Texts.STAGE, AccessService.refusalText).
 */
public final class ChannelTexts {
	// A channel that ended by itself or by the player (no cooldown, the price comes back)
	public static final String INTERRUPTED = "veldar.channel.interrupted";
	public static final String CANCELLED = "veldar.channel.cancelled";
	// The arrival at the Hearth
	public static final String ARRIVED = "veldar.channel.arrived";
	// What stands in the way of «К огню», at the start and again at the completion
	public static final String NO_HEARTH = "veldar.channel.no_hearth";
	public static final String MISSING = "veldar.channel.missing";
	public static final String OTHER_WORLD = "veldar.channel.other_world";
	public static final String BLOCKED = "veldar.channel.blocked";
	public static final String LAVA = "veldar.channel.lava";
	public static final String BORDER = "veldar.channel.border";

	// Every key above, for the lang test
	public static final List<String> KEYS = List.of(INTERRUPTED, CANCELLED, ARRIVED, NO_HEARTH, MISSING, OTHER_WORLD, BLOCKED, LAVA, BORDER);

	private ChannelTexts() {
	}
}
