package dev.veldar.rescue;

import java.util.List;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;

import dev.veldar.Veldar;
import dev.veldar.data.LodgeDebtState;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.scheduler.VeldarScheduler;
import dev.veldar.sign.SignIds;
import dev.veldar.sign.SignService;
import dev.veldar.text.Texts;

/**
 * «Долг Ложа» (docs/powers/iron_heart.md): after the edge of Набат, whatever its outcome, the maximum health is lower for
 * ten minutes. The node is shared with Порука (0.6.4), whose debt is bigger and does not add to this one: the larger cut
 * and the longer time act.
 * <p>
 * The truth is the attachment veldar:lodge_debt (the cut in health points and the ticks of play left, saved, not copied on
 * death: a new life owes nothing). The effect is an attribute modifier on MAX_HEALTH with its own id and no vanilla effect;
 * it is transient, so it is never written to the player's file, and it is put back at login and checked once a second.
 * The count runs in server ticks and only while the player is online (a pass every 20 ticks takes 20 off), so a relog
 * neither ends the debt nor lengthens it, and time off the server does not pay it. Server thread only.
 */
public final class LodgeDebt {
	public static final int PASS_PERIOD = 20;
	// The whole of the sign's ring: ten minutes of play, the debt of Набат; a longer debt (Порука, 0.6.4) shows a full ring first
	public static final int RING_TICKS = 12000;
	private static final Identifier MODIFIER = Veldar.id("lodge_debt");

	private LodgeDebt() {
	}

	public static void init() {
		ServerPlayerEvents.JOIN.register(LodgeDebt::restore);
		VeldarScheduler.every(PASS_PERIOD, "lodge_debt", server -> {
			for (ServerPlayer player : List.copyOf(server.getPlayerList().getPlayers())) {
				try {
					advance(player, PASS_PERIOD);
				} catch (RuntimeException e) {
					Veldar.LOGGER.error("[Veldar] Долг Ложа игрока {}: проход упал", player.getPlainTextName(), e);
				}
			}
		});
	}

	/**
	 * Lays the debt on: cut health points off the maximum for ticks of play. Over a debt that runs the larger cut and the
	 * longer time stand. The player is told when announce is set.
	 */
	public static void apply(ServerPlayer player, int cut, int ticks, boolean announce) {
		LodgeDebtState old = player.getAttached(VeldarAttachments.LODGE_DEBT);
		LodgeDebtState next = old == null ? new LodgeDebtState(cut, ticks)
			: new LodgeDebtState(Math.max(old.cut(), cut), Math.max(old.remaining(), ticks));
		player.setAttached(VeldarAttachments.LODGE_DEBT, next);
		put(player, next);
		sign(player, next);
		Veldar.LOGGER.info("[Veldar] Долг Ложа на {}: максимум здоровья минус {} на {}", player.getPlainTextName(), next.cut(),
			Texts.duration(next.remaining()).getString());
		if (announce) tell(player, next);
	}

	/** Takes ticks of play off the debt; it ends at 0 (the modifier goes, the player is told), else the modifier is made sure of. */
	public static void advance(ServerPlayer player, int ticks) {
		LodgeDebtState state = player.getAttached(VeldarAttachments.LODGE_DEBT);
		if (state == null) {
			remove(player);
			return;
		}
		if (state.remaining() <= ticks) {
			player.removeAttached(VeldarAttachments.LODGE_DEBT);
			remove(player);
			SignService.remove(player, SignIds.LODGE_DEBT);
			player.sendOverlayMessage(Texts.notice(Texts.LODGE_PAID).withStyle(ChatFormatting.GREEN));
			return;
		}
		LodgeDebtState next = new LodgeDebtState(state.cut(), state.remaining() - ticks);
		player.setAttached(VeldarAttachments.LODGE_DEBT, next);
		put(player, next);
		// A debt that was laid on while the sign was not there (a player who joined before the sign service did) is hung now
		if (!SignService.has(player, SignIds.LODGE_DEBT)) sign(player, next);
	}

	// Login: the modifier was never saved, so it is put back from the attachment, and the player is told what he owes
	private static void restore(ServerPlayer player) {
		LodgeDebtState state = player.getAttached(VeldarAttachments.LODGE_DEBT);
		if (state == null || state.remaining() <= 0) {
			if (state != null) player.removeAttached(VeldarAttachments.LODGE_DEBT);
			remove(player);
			SignService.remove(player, SignIds.LODGE_DEBT);
			return;
		}
		put(player, state);
		sign(player, state);
		tell(player, state);
	}

	/** The debt is cancelled (a test, and a death that ends it). */
	public static void clear(ServerPlayer player) {
		player.removeAttached(VeldarAttachments.LODGE_DEBT);
		remove(player);
		SignService.remove(player, SignIds.LODGE_DEBT);
	}

	public static boolean active(ServerPlayer player) {
		return player.getAttached(VeldarAttachments.LODGE_DEBT) != null;
	}

	/** The ticks of play the debt still has to run; 0 when there is none. */
	public static int remaining(ServerPlayer player) {
		LodgeDebtState state = player.getAttached(VeldarAttachments.LODGE_DEBT);
		return state == null ? 0 : state.remaining();
	}

	// The chain: the hearts the maximum is lower by as its number and the time left as its ring; set again with the same end sends nothing
	private static void sign(ServerPlayer player, LodgeDebtState state) {
		SignService.set(player, SignIds.LODGE_DEBT, Math.max(RING_TICKS, state.remaining()), state.remaining(), state.cut() / 2);
	}

	private static void put(ServerPlayer player, LodgeDebtState state) {
		AttributeInstance maxHealth = player.getAttribute(Attributes.MAX_HEALTH);
		if (maxHealth == null) return;
		// A modifier is replaced by identity, so a fresh copy of the same one would mark the attribute dirty and sync it every pass
		AttributeModifier present = maxHealth.getModifier(MODIFIER);
		if (present != null && present.amount() == -state.cut() && present.operation() == AttributeModifier.Operation.ADD_VALUE) return;
		maxHealth.addOrUpdateTransientModifier(new AttributeModifier(MODIFIER, -state.cut(), AttributeModifier.Operation.ADD_VALUE));
	}

	private static void remove(ServerPlayer player) {
		AttributeInstance maxHealth = player.getAttribute(Attributes.MAX_HEALTH);
		if (maxHealth != null && maxHealth.hasModifier(MODIFIER)) maxHealth.removeModifier(MODIFIER);
	}

	// In the chat, not on the action bar: the line of the outcome that laid the debt on is on the action bar in the same tick
	private static void tell(ServerPlayer player, LodgeDebtState state) {
		player.sendSystemMessage(Texts.prefixed(Component.translatable(Texts.LODGE_APPLIED, Texts.duration(state.remaining()),
			state.cut() / 2).withStyle(ChatFormatting.GOLD)));
	}
}
