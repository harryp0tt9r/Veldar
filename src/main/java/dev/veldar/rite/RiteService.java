package dev.veldar.rite;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.ToLongFunction;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;

import dev.veldar.sign.Feedback;
import dev.veldar.fx.VeldarSound;
import dev.veldar.Veldar;
import dev.veldar.artifact.Artifacts;
import dev.veldar.artifact.Notch;
import dev.veldar.data.ManaGrowth;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.mana.ManaRules;
import dev.veldar.mana.ManaService;
import dev.veldar.power.LoadoutService;
import dev.veldar.scheduler.VeldarScheduler;
import dev.veldar.text.Cues;
import dev.veldar.text.Cues.Cue;
import dev.veldar.sign.SignService;

/**
 * The Ether rites (docs/MANA_CORE.md, «Обряды Эфира», docs/dev/MANA_ECONOMY.md).
 * <p>
 * <b>Start.</b> A player sneaks and uses an empty main hand on a rite centre. The player must have finished the predecessor,
 * stand inside the structure and have the offering ready. A completed rite refuses repeat clicks.
 * <b>Hold.</b> The player must stay within break_distance blocks of where they began and take no damage. The server checks
 * the structure once a second. A move, damage, a broken structure or a change of world interrupts the rite. Logout, death
 * and respawn discard the hold.
 * <b>End.</b> The server rechecks the structure and the offering, consumes the offering and awards the flag and reserve.
 * The current Ether stays at its pre-rite value. Each genuine master the player owns and carries gets the rite's pinned
 * notch. The structure is shared and each player can use it once. Server thread only.
 */
public final class RiteService {
	public static final int LINE_WINDOW = 40;
	// The look at the structure and the countdown sign come once a second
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
			this.centre = centre.immutable();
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
			if (entity instanceof ServerPlayer player && damageTaken > 0.0F) broken(player);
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
		// Empty hands target a solid block. Check whether a well source lies in front of that target.
		Vec3 eye = who.getEyePosition();
		BlockHitResult sourceHit = level.clip(new ClipContext(eye, hit.getLocation(), ClipContext.Block.OUTLINE,
			ClipContext.Fluid.SOURCE_ONLY, who));
		BlockPos source = sourceHit.getBlockPos();
		if (sourceHit.getType() == HitResult.Type.BLOCK && who.level().getFluidState(source).isSource()
			&& EtherRites.all().values().stream().anyMatch(rite -> rite.pattern().waterSource()
				&& level.getBlockState(source).is(rite.pattern().centre())
				&& rite.pattern().ring().filter(ring -> RiteStructure.hasRim(who.level(), source, ring)).isPresent())) {
			InteractionResult result = attempt(who, source);
			if (result != InteractionResult.PASS) return result;
		}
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
			if (candidate.pattern().spire().isPresent()
				&& !level.getBlockState(pos.below()).is(candidate.pattern().spire().get().blocks())) continue;
			if (rite == null || (growth.has(rite.order()) && !growth.has(candidate.order()))) rite = candidate;
		}
		if (rite == null) return InteractionResult.PASS;
		if (growth.has(rite.order())) {
			refuse(player, rite);
			return InteractionResult.SUCCESS;
		}
		if (!growth.canDo(rite.order())) {
			if (rite.pattern().spire().isEmpty()) return InteractionResult.PASS;
			refuse(player, rite);
			return InteractionResult.SUCCESS;
		}
		RiteStructure.Missing missing = RiteStructure.check(level, pos, rite.pattern());
		if (missing != null) {
			missingPart(player, missing);
			return InteractionResult.SUCCESS;
		}
		if (holding(player)) {
			refuse(player, rite);
			return InteractionResult.SUCCESS;
		}
		// «Присесть внутри строения»: the player's block lies in the field the corners span (a rite from outside it is no rite)
		if (!inside(player, pos, rite.pattern())) {
			refuse(player, rite);
			return InteractionResult.SUCCESS;
		}
		if (rite.offering().isPresent() && rite.offering().get().payment(player, pos) == null) {
			refuseOffering(player, rite);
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

	private static void missingPart(ServerPlayer player, RiteStructure.Missing missing) {
		if (!lineAllowed(player)) return;
		switch (missing.kind()) {
			case CENTRE -> Feedback.RITE_CENTRE.show(player);
			case PILLAR -> Feedback.RITE_PILLAR.show(player, missing.corner() + 1);
			case TOPPER -> Feedback.RITE_TOPPER.show(player, missing.corner() + 1);
			default -> Feedback.EMPTY.show(player);
		}
	}

	private static void refuse(ServerPlayer player, EtherRite rite) {
		if (!lineAllowed(player)) return;
		Feedback.REFUSED.show(player);
		if (rite.pattern().spire().isEmpty()) Cues.play(player, Cue.REFUSE);
	}

	private static void refuseOffering(ServerPlayer player, EtherRite rite) {
		if (!lineAllowed(player)) return;
		if (rite.pattern().spire().isEmpty()) Cues.play(player, Cue.REFUSE);
		Feedback.EMPTY.show(player);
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
		SignService.set(player, Feedback.RITE.id, rite.holdTicks(), rite.holdTicks(), secondsOf(rite.holdTicks()));
		if (rite.pattern().spire().isEmpty()) {
			player.level().playSound(null, centre, VeldarSound.RITE_START.event(), SoundSource.BLOCKS, 1.0F, 0.8F);
		}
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
				broken(player);
				continue;
			}
			double reach = hold.rite.breakDistance();
			if (player.position().distanceToSqr(hold.start) > reach * reach) {
				broken(player);
				continue;
			}
			boolean finishing = now - hold.begin >= hold.rite.holdTicks();
			if (now >= hold.nextStructure || finishing) {
				hold.nextStructure = now + STRUCTURE_PERIOD;
				if (EtherRites.byOrder(hold.rite.order()).filter(hold.rite::equals).isEmpty()
					|| RiteStructure.check(player.level(), hold.centre, hold.rite.pattern()) != null) {
					broken(player);
					continue;
				}
			}
			if (finishing) {
				if (complete(player, hold.rite, hold.centre)) HOLDS.remove(player.getUUID());
				else broken(player);
				continue;
			}
			if (now >= hold.nextCountdown) {
				hold.nextCountdown = now + COUNTDOWN_PERIOD;
				int left = secondsOf((int) (hold.rite.holdTicks() - (now - hold.begin)));
				SignService.number(player, Feedback.RITE.id, left);
			}
		}
	}

	// The hold ends with the INTERRUPT cue (the player moved, was hurt, left the world or the structure broke); nothing was spent.
	// False when the player held nothing
	public static boolean broken(ServerPlayer player) {
		Hold hold = HOLDS.remove(player.getUUID());
		if (hold == null) return false;
		SignService.remove(player, Feedback.RITE.id);
		Feedback.STOPPED.show(player);
		if (hold.rite.pattern().spire().isEmpty()) Cues.play(player, Cue.INTERRUPT);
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
		Runnable payment = null;
		if (rite.offering().isPresent()) {
			payment = rite.offering().get().payment(player, centre);
			if (payment == null) return false;
		}
		// The Ether is read first: a player who never had a value would start the new, deeper flask full.
		ManaService.centi(player);
		if (payment != null) payment.run();
		player.setAttached(VeldarAttachments.MANA_GROWTH, growth.with(rite.order()));
		ManaService.refresh(player);
		int reserve = ManaRules.reserve(player);
		notch(player, rite);
		SignService.remove(player, Feedback.RITE.id);
		Feedback.DONE.show(player, reserve);
		ServerLevel level = player.level();
		if (rite.pattern().spire().isEmpty()) {
			LightPillar.start(level, Vec3.atBottomCenterOf(centre));
			level.playSound(null, centre, VeldarSound.RITE_FINISH.event(), SoundSource.BLOCKS, 1.4F, 1.3F);
		}
		Veldar.LOGGER.info("[Veldar] обряд Эфира {}: {} прошёл, резерв {}", rite.id(), player.getPlainTextName(), reserve);
		return true;
	}

	// A rite's dated notch is pinned on every genuine master the player owns and carries.
	private static void notch(ServerPlayer player, EtherRite rite) {
		String kind = switch (rite.order()) {
			case 1 -> Notch.AWAKENING;
			case 2 -> Notch.SATURATION;
			case 3 -> Notch.ABYSS;
			case 4 -> Notch.ASCENSION;
			default -> null;
		};
		if (kind == null) return;
		int day = Notch.day(player.level().getServer()) + 1;
		Notch notch = Notch.etherRite(kind, player.nameAndId(), day);
		for (ItemStack stack : ManaRules.ownMasters(player)) Artifacts.addNotch(stack, notch);
		LoadoutService.markDirty(player);
	}
}
