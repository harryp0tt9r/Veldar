package dev.veldar.protect;

import org.jspecify.annotations.Nullable;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import dev.veldar.data.VeldarAttachments;
import dev.veldar.item.VeldarItems;
import dev.veldar.power.Notice;
import dev.veldar.text.Texts;

/**
 * Why a protected stack or an artifact was refused, told to the player who clicked (§9.4, FT-C14). A menu click and an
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
		// A protected stack into a shulker box slot or a bundle: action bar
		CONTAINER(Texts.PROTECT_CONTAINER, Texts.PROTECT_CONTAINER_HEARTH, Notice.Channel.ACTION_BAR),
		// A protected stack in an anvil or a grindstone: chat
		MODIFY(Texts.PROTECT_MODIFY, Texts.PROTECT_MODIFY_HEARTH, Notice.Channel.CHAT),
		// An artifact as the second input that the merge would swallow (§9.3): chat
		MERGE(Texts.PROTECT_MERGE, Texts.PROTECT_MERGE, Notice.Channel.CHAT);

		private final String key;
		private final String hearthKey;
		private final Notice.Channel channel;

		Kind(String key, String hearthKey, Notice.Channel channel) {
			this.key = key;
			this.hearthKey = hearthKey;
			this.channel = channel;
		}

		// The Hearth item is no master: it is named itself
		public Notice notice(ItemStack stack) {
			return new Notice(Component.translatable(stack.is(VeldarItems.LAST_HEARTH) ? hearthKey : key), channel);
		}
	}

	private ProtectionNotice() {
	}

	// Tells the clicking player, if a click is running on this thread
	public static void refuse(Kind kind, ItemStack stack) {
		ServerPlayer player = CLICKER.get();
		if (player != null) refuse(player, kind, stack);
	}

	// True when the notice went out (not within THROTTLE ticks of the last one)
	public static boolean refuse(ServerPlayer player, Kind kind, ItemStack stack) {
		long now = player.level().getServer().getTickCount();
		if (!VeldarAttachments.runtime(player).takeNotice(now, THROTTLE, kind)) return false;
		kind.notice(stack).send(player);
		return true;
	}
}
