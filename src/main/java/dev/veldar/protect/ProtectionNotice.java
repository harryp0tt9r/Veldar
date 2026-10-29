package dev.veldar.protect;

import org.jspecify.annotations.Nullable;

import net.minecraft.server.level.ServerPlayer;

import dev.veldar.data.VeldarAttachments;
import dev.veldar.power.Notice;
import dev.veldar.text.Cues.Cue;

/**
 * That a protected stack or an artifact was refused, told to the player who clicked (§9.4, FT-C14): a sound (the REFUSE cue). A menu click and an
 * anvil rename packet run with their player in CLICKER (AbstractContainerMenuMixin, ServerGamePacketListenerImplMixin),
 * so the slot, bundle, anvil and grindstone hooks know whom to tell; a refusal outside them (a hopper, the client's own
 * slot prediction) stays silent. At most one notice per player per THROTTLE ticks, because a shift-click asks every
 * slot of a shulker box and a rename comes once per typed letter.
 */
public final class ProtectionNotice {
	public static final int THROTTLE = 20;
	// The player whose menu click runs on this thread: the integrated server and the client thread both run menu code
	public static final ThreadLocal<@Nullable ServerPlayer> CLICKER = new ThreadLocal<>();

	public enum Kind {
		// The Hearth item into a shulker box slot, or a protected stack into a bundle: the REFUSE cue
		CONTAINER(Notice.cue(Cue.REFUSE)),
		// A protected stack in an anvil or a grindstone: the REFUSE cue
		MODIFY(Notice.cue(Cue.REFUSE)),
		// An artifact as the second input that the merge would swallow (§9.3): the REFUSE cue
		MERGE(Notice.cue(Cue.REFUSE));

		private final Notice notice;

		Kind(Notice notice) {
			this.notice = notice;
		}

		public Notice notice() {
			return notice;
		}
	}

	private ProtectionNotice() {
	}

	// Tells the clicking player, if a click is running on this thread
	public static void refuse(Kind kind) {
		ServerPlayer player = CLICKER.get();
		if (player != null) refuse(player, kind);
	}

	// True when the notice went out (not within THROTTLE ticks of the last one)
	public static boolean refuse(ServerPlayer player, Kind kind) {
		long now = player.level().getServer().getTickCount();
		if (!VeldarAttachments.runtime(player).takeNotice(now, THROTTLE, kind)) return false;
		kind.notice().send(player);
		return true;
	}
}
