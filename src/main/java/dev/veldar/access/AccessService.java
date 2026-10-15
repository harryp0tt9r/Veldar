package dev.veldar.access;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.master.Masters;
import dev.veldar.protect.Protection;
import dev.veldar.text.Texts;

/**
 * Who may use an artifact (§2.8). Masters: the registry decides, the stack's snapshot never does. Player artifacts:
 * the component decides. No admin or operator bypass (D15). Strangers keep the vanilla power of a player artifact;
 * a master that does not answer gives a stranger nothing (A45, StrangerGuard).
 */
public final class AccessService {
	// A refusal notice repeats for the same item at most every two seconds
	public static final int NOTICE_WINDOW = 40;

	// The last notice a player got: key, item, server tick, and how many notices went out so far (tests)
	public record Notice(String key, Identifier item, long tick, int count) {
	}

	private static final Map<UUID, Notice> LAST_NOTICE = new HashMap<>();

	private AccessService() {
	}

	// Brings the stack up to date, then checks it
	public static AccessResult canUse(ServerPlayer player, ItemStack stack) {
		MasterRegistry registry = MasterRegistry.get(player.level().getServer());
		Reconciler.reconcile(stack, player, registry);
		return check(player.getUUID(), stack, registry);
	}

	// The check alone, for code that has just reconciled (the 0.1.9 loadout rebuild)
	public static AccessResult check(ServerPlayer player, ItemStack stack) {
		return check(player.getUUID(), stack, MasterRegistry.get(player.level().getServer()));
	}

	public static AccessResult check(UUID player, ItemStack stack, MasterRegistry registry) {
		ArtifactData data = Artifacts.data(stack);
		if (data == null) return Protection.isMasterItem(stack.getItem()) ? AccessResult.BLANK : AccessResult.NOT_ARTIFACT;
		if (data.master().isPresent()) {
			Identifier id = data.master().get();
			MasterEntry entry = registry.entry(id);
			if (Masters.byId(id).isEmpty() || entry == null || !entry.instance().equals(data.instance())) return AccessResult.TWIN;
			return entry.grants(player) ? AccessResult.GRANTED : AccessResult.DENIED;
		}
		return data.isOwner(player) || data.isAllowed(player) ? AccessResult.GRANTED : AccessResult.DENIED;
	}

	// By id, wherever the genuine stack is (/veldar-access): an unissued or unknown master answers to nobody
	public static AccessResult canUse(UUID player, Identifier master, MasterRegistry registry) {
		MasterEntry entry = registry.entry(master);
		if (Masters.byId(master).isEmpty() || entry == null) return AccessResult.TWIN;
		return entry.grants(player) ? AccessResult.GRANTED : AccessResult.DENIED;
	}

	// A master in any form: an id on the stack (genuine, twin, unknown id) or the master's own item (blank)
	public static boolean isMasterStack(ItemStack stack) {
		return Artifacts.isMaster(stack) || Protection.isMasterItem(stack.getItem());
	}

	// The refusal for a held master: «не признаёт вас» for a stranger, «молчит» for a twin or a blank
	public static boolean refuse(ServerPlayer player, ItemStack stack, AccessResult result) {
		return switch (result) {
			case DENIED -> notice(player, Texts.DENY, stack, ChatFormatting.RED);
			case TWIN -> notice(player, Texts.TWIN, stack, ChatFormatting.GRAY);
			case BLANK -> notice(player, Texts.BLANK, stack, ChatFormatting.GRAY);
			default -> false;
		};
	}

	/**
	 * The refusal of a stack that does not answer, without the prefix and unthrottled (a key press is deliberate): red
	 * «не признаёт вас» for a stranger, gray «молчит» for a twin or a blank; null for any other result.
	 */
	public static @Nullable MutableComponent refusalText(ItemStack stack, AccessResult result) {
		return switch (result) {
			case DENIED -> Component.translatable(Texts.DENY, Artifacts.label(stack)).withStyle(ChatFormatting.RED);
			case TWIN -> Component.translatable(Texts.TWIN, Artifacts.label(stack)).withStyle(ChatFormatting.GRAY);
			case BLANK -> Component.translatable(Texts.BLANK, Artifacts.label(stack)).withStyle(ChatFormatting.GRAY);
			default -> null;
		};
	}

	/**
	 * An action bar line «[Наследие] <text>» with the stack's name as the argument. The same key for the same item is
	 * sent at most once per NOTICE_WINDOW; true when sent.
	 */
	public static boolean notice(ServerPlayer player, String key, ItemStack stack, ChatFormatting color) {
		long now = player.level().getServer().getTickCount();
		Identifier item = BuiltInRegistries.ITEM.getKey(stack.getItem());
		Notice last = LAST_NOTICE.get(player.getUUID());
		if (last != null && last.key().equals(key) && last.item().equals(item) && now - last.tick() < NOTICE_WINDOW && now >= last.tick()) {
			return false;
		}
		LAST_NOTICE.put(player.getUUID(), new Notice(key, item, now, last == null ? 1 : last.count() + 1));
		player.sendOverlayMessage(Texts.prefixed(Component.translatable(key, Artifacts.label(stack)).withStyle(color)));
		return true;
	}

	public static @Nullable Notice lastNotice(UUID player) {
		return LAST_NOTICE.get(player);
	}

	// The player left: the throttle starts over next time
	static void forget(UUID player) {
		LAST_NOTICE.remove(player);
	}
}
