package dev.veldar.channel;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;

import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

import dev.veldar.Veldar;
import dev.veldar.access.AccessResult;
import dev.veldar.access.AccessService;
import dev.veldar.artifact.Artifacts;
import dev.veldar.combat.CombatClock;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.mana.ManaService;
import dev.veldar.power.EffectResult;
import dev.veldar.power.LoadoutEntry;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.Notice;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerDef;
import dev.veldar.power.Powers;
import dev.veldar.scheduler.VeldarScheduler;
import dev.veldar.text.Texts;

/**
 * The channel (0.2.13, docs/MANA_CORE.md «Как списывается», docs/dev/powers/lodestar.md): a power that takes time. One
 * channel of one player at a time, in server memory, run once a tick by the scheduler over the set of channelling players
 * (not by the player's tick, so a fake player channels too). The press that starts it goes through the dispatcher, whose
 * gate (access, stage, combat hours, cooldown, the price and the remainder rule) already let it by; the effect hands the
 * press to start, which takes the price now and answers PENDING: the press counts as fired and no cooldown starts.
 * <p>
 * The channel ends one of three ways. It completes when it has run its duration: access, stage and the combat hours are
 * asked again, then the power's own checks (ChannelBehaviour.recheck), then its effect; the cooldown starts then, from the
 * live stack. It is interrupted by damage taken, a change of world, death or leaving, which cost the player nothing, or
 * cancelled by the player: a second start of the power, the use key let go (a channel the held key started), or the main
 * hand no longer holding the same item instance. Every end but the completion gives back exactly what the start took,
 * once, and starts no cooldown; the channel is out of the map before anything is given back or done, so nothing runs
 * twice. A refusal at the completion is an end of that kind with its own text. Movement does not interrupt.
 * <p>
 * A press by the key asks for the instance in the main hand and a held use key for the use state too; both are looked at
 * every tick. The state is server memory, dropped when the server stops and started. Server thread only.
 */
public final class ChannelService {
	/** Why a channel ended without completing, and what the player is told (nothing for the last three). */
	public enum Reason {
		DAMAGE(ChannelTexts.INTERRUPTED, ChatFormatting.RED),
		WORLD(ChannelTexts.INTERRUPTED, ChatFormatting.RED),
		CANCEL(ChannelTexts.CANCELLED, ChatFormatting.GRAY),
		// Dead, gone or no longer the same player: nobody to tell
		DEATH(null, null),
		LEAVE(null, null),
		GONE(null, null);

		private final @Nullable String key;
		private final @Nullable ChatFormatting color;

		Reason(@Nullable String key, @Nullable ChatFormatting color) {
			this.key = key;
			this.color = color;
		}

		// The line the player reads, without the prefix; null when this end is silent
		public @Nullable Component text() {
			return key == null ? null : Component.translatable(key).withStyle(color);
		}
	}

	// In start order: a pass is the same whatever the order, and a test reads it back stable
	private static final Map<UUID, Channel> CHANNELS = new LinkedHashMap<>();

	private ChannelService() {
	}

	public static void init() {
		VeldarScheduler.every(1, "channel", ChannelService::tickAll);
		// A hit that landed interrupts from CombatEvents.afterDamage (the router, after the combat clock). A killing blow is no
		// AFTER_DAMAGE, so the death has its own
		ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
			if (entity instanceof ServerPlayer player) end(player, Reason.DEATH);
		});
		// Before the state of the player is dropped (the Ether first, then the save): the refund is saved with him
		ServerPlayerEvents.LEAVE.register(player -> end(player, Reason.LEAVE));
		ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, origin, destination) -> end(player, Reason.WORLD));
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> CHANNELS.clear());
		ServerLifecycleEvents.SERVER_STARTING.register(server -> CHANNELS.clear());
	}

	// ----- Start

	/**
	 * Starts a channel of this press: the price is taken now (all or nothing, ManaService.cost after its hooks), the first
	 * sound goes, and the answer is PENDING. Called from a power's apply, after the dispatcher's gate; a channel still
	 * running for the player (it is ended without a word first, an entity left behind by a respawn gives its price back to
	 * the new one) never survives into a second.
	 */
	public static EffectResult start(PowerContext ctx, ChannelBehaviour behaviour) {
		ServerPlayer player = ctx.player();
		Channel running = of(player);
		if (running != null) end(player, Reason.GONE);
		int charged = ManaService.cost(ctx) * 100;
		if (charged > 0 && !ManaService.spend(player, charged, ctx.power().id())) {
			// The gate checked the Ether this tick: nothing to do here but not to start
			Component name = PowerDef.name(ctx.power().id()).withStyle(ChatFormatting.AQUA);
			return EffectResult.refused(Notice.actionBar(Component.translatable(Texts.NO_MANA, name, ManaService.units(ManaService.centi(player)),
				charged / 100).withStyle(ChatFormatting.RED)));
		}
		UUID instance = LoadoutService.instanceIn(player, ctx.slot());
		if (instance == null) {
			// The slot holds no artifact any more: the gate looked at it a moment ago, so this is a race
			ManaService.refund(player, charged, ctx.power().id());
			return EffectResult.refused(Notice.actionBar(Component.translatable(Texts.NO_POWER, PowerDef.name(ctx.power().id())).withStyle(ChatFormatting.GRAY)));
		}
		Channel channel = new Channel(player, ctx, behaviour, instance, charged, Math.max(1, behaviour.duration(ctx)));
		CHANNELS.put(player.getUUID(), channel);
		Veldar.LOGGER.info("[Veldar] {}: канал {} начат ({} тиков, эфир {})", player.getPlainTextName(), ctx.power().id(), channel.duration(),
			charged / 100);
		behaviour.started(channel);
		return EffectResult.pending();
	}

	// ----- Looking

	/** The player's running channel, null when there is none. One left by an earlier entity of the same player is given back first. */
	public static @Nullable Channel of(ServerPlayer player) {
		Channel channel = CHANNELS.get(player.getUUID());
		if (channel == null) return null;
		if (channel.player() != player) {
			CHANNELS.remove(player.getUUID(), channel);
			giveBack(player, channel);
			return null;
		}
		return channel;
	}

	public static boolean running(ServerPlayer player) {
		return of(player) != null;
	}

	// ----- Ending

	/**
	 * Ends the player's channel without completing it: out of the map, the price given back whole, the text of the reason
	 * to the player if it has one. False when none was running. A second press of the power uses this with notify false
	 * (the dispatcher says the line).
	 */
	public static boolean end(ServerPlayer player, Reason reason) {
		return end(player, reason, true);
	}

	public static boolean end(ServerPlayer player, Reason reason, boolean notify) {
		Channel channel = of(player);
		if (channel == null || !CHANNELS.remove(player.getUUID(), channel)) return false;
		giveBack(player, channel);
		Veldar.LOGGER.info("[Veldar] {}: канал {} прерван ({}, прошло {} из {} тиков)", player.getPlainTextName(), channel.context().power().id(),
			reason, channel.age(), channel.duration());
		Component text = reason.text();
		if (notify && text != null) Notice.actionBar(text).send(player);
		return true;
	}

	/** The use key was let go: ends a channel the held key started, cancelling it; a channel a press of the key started goes on. */
	public static boolean released(ServerPlayer player) {
		Channel channel = of(player);
		return channel != null && channel.held() && end(player, Reason.CANCEL);
	}

	// What the start took goes back, whole, to the player entity at hand
	private static void giveBack(ServerPlayer player, Channel channel) {
		ManaService.refund(player, channel.charged(), channel.context().power().id());
	}

	// ----- The tick

	private static void tickAll(MinecraftServer server) {
		for (Channel channel : new ArrayList<>(CHANNELS.values())) {
			try {
				step(server, channel);
			} catch (RuntimeException e) {
				// Whatever went wrong, the player is not left paying for a channel that will never end
				Veldar.LOGGER.error("[Veldar] канал игрока {} упал, цена возвращена", channel.player().getPlainTextName(), e);
				if (CHANNELS.remove(channel.player().getUUID(), channel)) giveBack(channel.player(), channel);
			}
		}
	}

	/** One tick of one player's channel, what the scheduler does for every channelling player (a test drives it by hand). */
	public static void tick(ServerPlayer player) {
		Channel channel = of(player);
		if (channel != null) step(player.level().getServer(), channel);
	}

	private static void step(MinecraftServer server, Channel channel) {
		ServerPlayer player = channel.player();
		if (player.isRemoved()) {
			// A new entity of the same player (the way back from the End): the price goes to the one that is online
			CHANNELS.remove(player.getUUID(), channel);
			ServerPlayer current = server.getPlayerList().getPlayer(player.getUUID());
			if (current != null && current != player) giveBack(current, channel);
			return;
		}
		if (!player.isAlive() || player.isSpectator()) {
			end(player, Reason.GONE);
			return;
		}
		if (player.level() != channel.level()) {
			end(player, Reason.WORLD);
			return;
		}
		if (!stillHolds(player, channel)) {
			end(player, Reason.CANCEL);
			return;
		}
		if (Powers.def(channel.context().power().id()).isEmpty()) {
			// A reload took the power away
			end(player, Reason.GONE);
			return;
		}
		channel.advance();
		channel.behaviour().tick(channel);
		if (channel.age() >= channel.duration()) complete(channel);
	}

	// The main hand holds the instance that started it, and for a held use key the player is still using it
	private static boolean stillHolds(ServerPlayer player, Channel channel) {
		if (!channel.instance().equals(LoadoutService.instanceIn(player, channel.context().slot()))) return false;
		if (!channel.held()) return true;
		return player.isUsingItem() && player.getUsedItemHand() == InteractionHand.MAIN_HAND;
	}

	// ----- The completion

	private static void complete(Channel channel) {
		ServerPlayer player = channel.player();
		// Out first: nothing below can reach it again, and the teleport's own events find no channel
		if (!CHANNELS.remove(player.getUUID(), channel)) return;
		PowerContext started = channel.context();
		LoadoutEntry entry = LoadoutService.verified(player).entries().stream()
			.filter(e -> e.slot() == started.slot() && e.power().id().equals(started.power().id())).findFirst().orElse(null);
		if (entry == null) {
			// The item no longer carries the power: a reload took the grant
			Veldar.LOGGER.info("[Veldar] {}: канал {} не завершён, у вещи больше нет этой силы", player.getPlainTextName(), started.power().id());
			giveBack(player, channel);
			return;
		}
		ItemStack stack = player.getItemBySlot(entry.slot().equipmentSlot());
		Component refusal;
		boolean carried = false;
		try {
			refusal = refusalAtCompletion(player, entry, stack);
			if (refusal == null) refusal = channel.behaviour().recheck(channel);
			if (refusal == null) carried = channel.behaviour().complete(channel);
		} catch (RuntimeException e) {
			// The channel is out of the map already: the price must not be lost with it
			giveBack(player, channel);
			throw e;
		}
		if (refusal != null) {
			Veldar.LOGGER.info("[Veldar] {}: канал {} отказан при завершении: {}", player.getPlainTextName(), started.power().id(), refusal.getString());
			giveBack(player, channel);
			Notice.actionBar(refusal).send(player);
			return;
		}
		if (!carried) {
			giveBack(player, channel);
			return;
		}
		// The live stack: its memory tier now cuts the cooldown, not the tier of the press
		CooldownService.start(new PowerContext(player, stack, entry.slot(), entry.power(), entry.grant(), entry.grant().key(), started.held()));
		channel.behaviour().arrived(channel);
	}

	/**
	 * What the dispatcher checked at the start, asked again at the end, in its order: access, then the stage, then the combat
	 * hours. The text the player is told, or null when all of it still holds.
	 */
	private static @Nullable Component refusalAtCompletion(ServerPlayer player, LoadoutEntry entry, ItemStack stack) {
		if (entry.access() != AccessResult.GRANTED) {
			Component text = AccessService.refusalText(stack, entry.access());
			return text != null ? text : Component.translatable(Texts.DENY, Artifacts.label(stack)).withStyle(ChatFormatting.RED);
		}
		if (!entry.sounding()) return Component.translatable(Texts.STAGE, Artifacts.label(stack)).withStyle(ChatFormatting.GRAY);
		if (CombatClock.silences(player, entry.power())) {
			Component name = PowerDef.name(entry.power().id()).withStyle(ChatFormatting.AQUA);
			return Component.translatable(Texts.SILENT_IN_COMBAT, name).withStyle(ChatFormatting.RED);
		}
		return null;
	}

	// ----- Tests

	// Tests only: the whole map, to put back after a step that clears it
	public static Map<UUID, Channel> snapshot() {
		return new LinkedHashMap<>(CHANNELS);
	}

	public static void restore(Map<UUID, Channel> saved) {
		CHANNELS.clear();
		CHANNELS.putAll(saved);
	}

	// Tests only: every channel forgotten, nothing given back
	public static void clear() {
		CHANNELS.clear();
	}
}
