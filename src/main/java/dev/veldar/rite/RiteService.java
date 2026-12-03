package dev.veldar.rite;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.ToLongFunction;

import org.jspecify.annotations.Nullable;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;

import dev.veldar.Veldar;
import dev.veldar.artifact.Artifacts;
import dev.veldar.artifact.Notch;
import dev.veldar.data.ManaGrowth;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.mana.ManaRules;
import dev.veldar.mana.ManaService;
import dev.veldar.power.LoadoutService;
import dev.veldar.scheduler.VeldarScheduler;
import dev.veldar.text.Texts;

/**
 * The Ether rites (docs/MANA_CORE.md, «Обряды Эфира», docs/dev/MANA_ECONOMY.md): the first one today, the «Обряд
 * пробуждения» in the «кострище».
 * <p>
 * <b>Start.</b> A player who sneaks and uses an empty main hand on a block that is the centre of a rite's structure (any
 * game mode but spectator; no master item is needed, the Ether is for everyone). The click is consumed. The checks go in
 * this order, each with its line in the chat: the rite is done already; the structure is wrong (a short plan and the first
 * part missing); the player already holds a rite; the player stands outside the field of the structure («Присесть внутри
 * строения»). A rite whose predecessor is not done is not offered (the click passes).
 * <b>Hold.</b> The server counts hold_ticks from the start, without a client packet. The player must stay within
 * break_distance blocks of where he began and take no damage; the structure is looked at once a second. A move, damage, a
 * broken structure, a change of world ends it with a line and spends nothing; a logout, a death or a respawn ends it silently.
 * <b>End.</b> The flag is set (ManaGrowth), the reserve grows by the rite's gain and the client is told; the Ether itself is
 * not touched, so the new depth is empty; a chat line, a pinned Зарубка «Пробуждение: день N» on every genuine master the
 * player owns and carries, the light pillar and a sound. A built structure serves every player once each. The refusal lines
 * repeat at most once in LINE_WINDOW ticks per player (a held right click sends a use every four ticks). The clock is the
 * server tick counter (a seam for tests). Server thread only.
 */
public final class RiteService {
	public static final int LINE_WINDOW = 40;
	// The look at the structure and the countdown line on the action bar come once a second
	public static final int STRUCTURE_PERIOD = 20;
	public static final int COUNTDOWN_PERIOD = 20;

	private static final class Hold {
		final ServerPlayer player;
		final EtherRite rite;
		final ResourceKey<Level> level;
		final BlockPos centre;
		final Vec3 start;
		final long begin;
		long nextStructure;
		long nextCountdown;

		Hold(ServerPlayer player, EtherRite rite, BlockPos centre, long begin) {
			this.player = player;
			this.rite = rite;
			this.level = player.level().dimension();
			this.centre = centre;
			this.start = player.position();
			this.begin = begin;
			this.nextStructure = begin + STRUCTURE_PERIOD;
			this.nextCountdown = begin + COUNTDOWN_PERIOD;
		}
	}

	private static final Map<UUID, Hold> HOLDS = new HashMap<>();
	// When a refusal line last went to a player
	private static final Map<UUID, Long> LINES = new HashMap<>();
	private static volatile ToLongFunction<MinecraftServer> clock = MinecraftServer::getTickCount;

	private RiteService() {
	}

	public static void init() {
		EtherRites.register();
		LightPillar.init();
		UseBlockCallback.EVENT.register(RiteService::onUse);
		ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamage, damageTaken, blocked) -> {
			if (entity instanceof ServerPlayer player && damageTaken > 0.0F) broken(player, RiteTexts.BROKEN_DAMAGE);
		});
		ServerPlayerEvents.LEAVE.register(player -> forget(player.getUUID()));
		VeldarScheduler.every(1, "rites", RiteService::pass);
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> clear());
		ServerLifecycleEvents.SERVER_STARTING.register(server -> clear());
	}

	// Replaces the clock (the server tick counter by default), for tests; returns the one that was there
	public static ToLongFunction<MinecraftServer> setClock(@Nullable ToLongFunction<MinecraftServer> replacement) {
		ToLongFunction<MinecraftServer> before = clock;
		clock = replacement != null ? replacement : MinecraftServer::getTickCount;
		return before;
	}

	private static long now(MinecraftServer server) {
		return clock.applyAsLong(server);
	}

	public static boolean holding(ServerPlayer player) {
		return HOLDS.containsKey(player.getUUID());
	}

	// Ticks the player's hold has run, -1 when he holds nothing (tests)
	public static long held(ServerPlayer player) {
		Hold hold = HOLDS.get(player.getUUID());
		return hold == null ? -1 : now(player.level().getServer()) - hold.begin;
	}

	public static void forget(UUID player) {
		HOLDS.remove(player);
		LINES.remove(player);
	}

	// Server stop or start, and tests: every hold and every throttle forgotten
	public static void clear() {
		HOLDS.clear();
		LINES.clear();
	}

	// ----- The click

	private static InteractionResult onUse(Player player, Level level, InteractionHand hand, BlockHitResult hit) {
		if (level.isClientSide() || !(player instanceof ServerPlayer who) || hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
		if (who.isSpectator() || !who.isShiftKeyDown() || !who.getMainHandItem().isEmpty()) return InteractionResult.PASS;
		return attempt(who, hit.getBlockPos());
	}

	/**
	 * The player (sneaking, empty hand, not a spectator: the caller has looked) used the block. SUCCESS when it is the centre
	 * of a rite, whatever came of it; PASS otherwise.
	 */
	public static InteractionResult attempt(ServerPlayer player, BlockPos pos) {
		ServerLevel level = player.level();
		BlockState state = level.getBlockState(pos);
		ManaGrowth growth = VeldarAttachments.growth(player);
		EtherRite rite = null;
		for (EtherRite candidate : sorted()) {
			if (!state.is(candidate.pattern().centre())) continue;
			if (rite == null || (growth.has(rite.order()) && !growth.has(candidate.order()))) rite = candidate;
		}
		if (rite == null) return InteractionResult.PASS;
		if (growth.has(rite.order())) {
			line(player, Component.translatable(RiteTexts.DONE_ALREADY).withStyle(ChatFormatting.GRAY));
			return InteractionResult.SUCCESS;
		}
		if (!growth.canDo(rite.order())) return InteractionResult.PASS;
		RiteStructure.Missing missing = RiteStructure.check(level, pos, rite.pattern());
		if (missing != null) {
			plan(player, rite, missing);
			return InteractionResult.SUCCESS;
		}
		if (holding(player)) {
			line(player, Component.translatable(RiteTexts.BUSY).withStyle(ChatFormatting.GRAY));
			return InteractionResult.SUCCESS;
		}
		// «Присесть внутри строения»: the player's block lies in the field the corners span (a rite from outside it is no rite)
		if (!inside(player, pos, rite.pattern())) {
			line(player, Component.translatable(RiteTexts.OUTSIDE).withStyle(ChatFormatting.GRAY));
			return InteractionResult.SUCCESS;
		}
		begin(player, rite, pos);
		return InteractionResult.SUCCESS;
	}

	private static boolean inside(ServerPlayer player, BlockPos centre, RitePattern pattern) {
		int reach = pattern.reach();
		return Math.abs(player.getBlockX() - centre.getX()) <= reach && Math.abs(player.getBlockZ() - centre.getZ()) <= reach;
	}

	private static List<EtherRite> sorted() {
		List<EtherRite> rites = new ArrayList<>(EtherRites.all().values());
		rites.sort((a, b) -> Integer.compare(a.order(), b.order()));
		return rites;
	}

	// The chat plan: the prefix on its first line, the rest indented in gray
	private static void plan(ServerPlayer player, EtherRite rite, RiteStructure.Missing missing) {
		if (!lineAllowed(player)) return;
		List<Component> lines = RiteStructure.plan(rite.pattern(), missing);
		for (int i = 0; i < lines.size(); i++) {
			Component line = lines.get(i);
			player.sendSystemMessage(i == 0 ? Texts.prefixed(line) : Component.literal("  ").append(line).withStyle(ChatFormatting.GRAY));
		}
	}

	private static void line(ServerPlayer player, Component body) {
		if (lineAllowed(player)) player.sendSystemMessage(Texts.prefixed(body));
	}

	private static boolean lineAllowed(ServerPlayer player) {
		long now = now(player.level().getServer());
		Long last = LINES.get(player.getUUID());
		if (last != null && now >= last && now - last < LINE_WINDOW) return false;
		LINES.put(player.getUUID(), now);
		return true;
	}

	// ----- The hold

	private static void begin(ServerPlayer player, EtherRite rite, BlockPos centre) {
		long now = now(player.level().getServer());
		HOLDS.put(player.getUUID(), new Hold(player, rite, centre, now));
		player.sendSystemMessage(Texts.prefixed(Component.translatable(RiteTexts.START, secondsOf(rite.holdTicks())).withStyle(ChatFormatting.GOLD)));
		player.level().playSound(null, centre, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 1.0F, 0.8F);
	}

	private static int secondsOf(int ticks) {
		return (ticks + 19) / 20;
	}

	/** The pass of every tick: each hold's move, structure, countdown and end, in that order. */
	public static void pass(MinecraftServer server) {
		if (HOLDS.isEmpty()) return;
		long now = now(server);
		for (Hold hold : List.copyOf(HOLDS.values())) {
			ServerPlayer player = hold.player;
			// A player who left, died or was replaced (a respawn) has no hold
			if (server.getPlayerList().getPlayer(player.getUUID()) != player || !player.isAlive() || player.isRemoved()) {
				HOLDS.remove(player.getUUID());
				continue;
			}
			if (player.level().dimension() != hold.level || player.isSpectator()) {
				broken(player, RiteTexts.BROKEN_WORLD);
				continue;
			}
			double reach = hold.rite.breakDistance();
			if (player.position().distanceToSqr(hold.start) > reach * reach) {
				broken(player, RiteTexts.BROKEN_MOVED);
				continue;
			}
			if (now >= hold.nextStructure) {
				hold.nextStructure = now + STRUCTURE_PERIOD;
				if (RiteStructure.check(player.level(), hold.centre, hold.rite.pattern()) != null) {
					broken(player, RiteTexts.BROKEN_STRUCTURE);
					continue;
				}
			}
			if (now - hold.begin >= hold.rite.holdTicks()) {
				HOLDS.remove(player.getUUID());
				complete(player, hold.rite, hold.centre);
				continue;
			}
			if (now >= hold.nextCountdown) {
				hold.nextCountdown = now + COUNTDOWN_PERIOD;
				int left = secondsOf((int) (hold.rite.holdTicks() - (now - hold.begin)));
				player.sendOverlayMessage(Texts.prefixed(Component.translatable(RiteTexts.COUNTDOWN, left).withStyle(ChatFormatting.GOLD)));
			}
		}
	}

	// The hold ends with the reason told; nothing was spent. False when the player held nothing
	public static boolean broken(ServerPlayer player, String reasonKey) {
		Hold hold = HOLDS.remove(player.getUUID());
		if (hold == null) return false;
		player.sendSystemMessage(Texts.prefixed(Component.translatable(RiteTexts.BROKEN).withStyle(ChatFormatting.RED)
			.append(" ").append(Component.translatable(reasonKey))));
		return true;
	}

	// ----- The end

	/**
	 * Gives the rite to the player: false (and nothing done) when it may not be done now, not done yet and its predecessor
	 * done. The flag, the reserve told to the client, the line, the Зарубка, the pillar and the sound; the Ether is not touched.
	 */
	public static boolean complete(ServerPlayer player, EtherRite rite, BlockPos centre) {
		ManaGrowth growth = VeldarAttachments.growth(player);
		if (!growth.canDo(rite.order())) return false;
		// The Ether is read first: a player who never had a value would start the new, deeper flask full
		ManaService.centi(player);
		player.setAttached(VeldarAttachments.MANA_GROWTH, growth.with(rite.order()));
		ManaService.refresh(player);
		int reserve = ManaRules.reserve(player);
		player.sendSystemMessage(Texts.prefixed(Component.translatable(RiteTexts.DONE, reserve).withStyle(ChatFormatting.GOLD)));
		notch(player, rite);
		ServerLevel level = player.level();
		LightPillar.start(level, Vec3.atBottomCenterOf(centre));
		level.playSound(null, centre, SoundEvents.BEACON_ACTIVATE, SoundSource.BLOCKS, 1.4F, 1.3F);
		Veldar.LOGGER.info("[Veldar] обряд Эфира {}: {} прошёл, резерв {}", rite.id(), player.getPlainTextName(), reserve);
		return true;
	}

	// «Пробуждение: день N» pinned on every genuine master the player owns and carries (none: no notch, the rite still counts)
	private static void notch(ServerPlayer player, EtherRite rite) {
		if (rite.order() != 1) return;
		int day = Notch.day(player.level().getServer()) + 1;
		for (ItemStack stack : ManaRules.ownMasters(player)) Artifacts.addNotch(stack, Notch.awakening(player.nameAndId(), day));
		LoadoutService.markDirty(player);
	}
}
