package dev.veldar.serpent;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

import dev.veldar.sign.Feedback;
import dev.veldar.Veldar;
import dev.veldar.access.AccessService;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;
import dev.veldar.block.BlockBreaker;
import dev.veldar.block.Columns;
import dev.veldar.data.MasterRegistry;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.mana.ManaService;
import dev.veldar.sensitive.SensitivePulses;
import dev.veldar.path.PathCrawler;
import dev.veldar.power.EffectResult;
import dev.veldar.power.LoadoutEntry;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.Notice;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerEffect;
import dev.veldar.power.PowerEffects;
import dev.veldar.power.PowerSlot;
import dev.veldar.scheduler.VeldarScheduler;
import dev.veldar.serpent.BindweedSearch.Endpoint;

/** An excavation order from the last hidden vein reached with Bindweed. */
public final class Tunnel implements PowerEffect {
	public static final Identifier POWER = Veldar.id("tunnel");
	private static final int READY_TICKS = 240;
	private static final int WORK_TICKS = 600;
	private static final int GLOBAL_NODES_PER_TICK = 128;
	private static final int JOB_NODES_PER_TICK = 32;
	private static final int MAX_NODES = 2048;
	private static final double DISTANCE_SQUARED = BlockBreaker.MAX_DISTANCE * BlockBreaker.MAX_DISTANCE;
	private static final Map<ServerPlayer, Long> SEARCH = new HashMap<>();
	private static final Map<ServerPlayer, Discovery> READY = new HashMap<>();
	private static final Map<ServerPlayer, Active> WORK = new HashMap<>();
	private static long searches;
	private static int budgetTick;
	private static int budgetUsed;

	private record Active(BlockBreaker.Job job, Work work) {
		void stop() {
			work.result = Message.TARGET;
			job.cancel();
		}
	}

	private record Discovery(ServerLevel level, UUID instance, Endpoint endpoint, @Nullable String requested, long expires) {
	}

	private enum Message {
		TARGET, BLOCKED, ETHER, DONE
	}

	private Tunnel() {
	}

	public static void init() {
		PowerEffects.register(POWER, new Tunnel());
		ServerPlayerEvents.LEAVE.register(Tunnel::invalidate);
		ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, from, to) -> invalidate(player));
		ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> invalidate(oldPlayer));
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
			SEARCH.clear();
			READY.clear();
			WORK.clear();
			budgetUsed = 0;
		});
		VeldarScheduler.every(1, "tunnel timeout", server -> {
			for (Active active : List.copyOf(WORK.values())) {
				if (active.job().level().getServer() == server && active.work().expired()) active.stop();
			}
		});
		VeldarScheduler.every(10, "tunnel readiness", server -> READY.entrySet().removeIf(entry ->
			entry.getValue().expires() <= entry.getKey().level().getGameTime() || !holds(entry.getKey(), entry.getValue())));
	}

	static long newSearch(ServerPlayer player) {
		invalidate(player);
		long ticket = ++searches;
		SEARCH.put(player, ticket);
		return ticket;
	}

	static void invalidate(ServerPlayer player) {
		SEARCH.remove(player);
		READY.remove(player);
		Active active = WORK.get(player);
		if (active != null) active.stop();
	}

	static void remember(ServerPlayer player, @Nullable UUID instance, Endpoint endpoint, @Nullable String requested, long ticket) {
		if (!SEARCH.remove(player, ticket) || endpoint.exposed() || instance == null) return;
		ServerLevel level = player.level();
		var found = new Discovery(level, instance, endpoint, requested, level.getGameTime() + READY_TICKS);
		if (!holds(player, found) || !oreAvailable(player, found)) return;
		READY.put(player, found);
		// Bindweed shows its wall sign and distance on this same tick.
	}

	@Override
	public boolean managesPrice() {
		return true;
	}

	@Override
	public EffectResult apply(PowerContext context) {
		ServerPlayer player = context.player();
		if (!BlockBreaker.jobsOf(player).isEmpty()) return EffectResult.refused(Notice.sign(Feedback.WAIT));
		Discovery found = READY.get(player);
		if (found == null || found.expires() <= player.level().getGameTime() || !holds(player, found)
			|| !oreAvailable(player, found) || Bindweed.endpointDistance(player, found.endpoint()) > 3.0
			|| !Bindweed.seesFace(player, found.endpoint())) return EffectResult.refused(Notice.sign(Feedback.REFUSED));
		BlockPos start = player.blockPosition();
		if (!PathCrawler.standable(player.level(), start)) return EffectResult.refused(Notice.sign(Feedback.REFUSED));

		READY.remove(player);
		Work work = new Work(context, found, start);
		WORK.put(player, new Active(BlockBreaker.submit(player, found.instance(), 0, 1, work), work));
		return EffectResult.pending();
	}

	private static boolean holds(ServerPlayer player, Discovery found) {
		if (player.level() != found.level() || !player.isAlive() || player.isRemoved() || player.isSpectator()
			|| !Objects.equals(found.requested(), player.getAttached(VeldarAttachments.BINDWEED_TARGET))) return false;
		var stack = player.getMainHandItem();
		ArtifactData artifact = Artifacts.data(stack);
		if (artifact == null || !found.instance().equals(artifact.instance()) || !AccessService.canUse(player, stack).granted()) return false;
		LoadoutEntry entry = LoadoutService.sounding(player, POWER);
		if (entry == null || entry.slot() != PowerSlot.MAINHAND || !found.instance().equals(entry.instance())) return false;
		MasterRegistry registry = MasterRegistry.get(found.level().getServer());
		return LoadoutService.stage(artifact, registry) >= entry.grant().minStage()
			&& LoadoutService.tuningAvailable(stack, entry.grant(), registry);
	}

	private static boolean oreAvailable(ServerPlayer player, Discovery found) {
		var vein = found.endpoint().vein();
		ServerLevel level = found.level();
		BlockState ore = PathCrawler.loadedBlock(level, vein.pos());
		return ore != null && vein.kind().matches(ore) && level.getWorldBorder().isWithinBounds(vein.pos())
			&& Columns.protectLoaded(level, player, vein.pos(), ore) == null;
	}

	private static int takePlanningBudget(ServerLevel level, int remaining) {
		int tick = level.getServer().getTickCount();
		if (budgetTick != tick) {
			budgetTick = tick;
			budgetUsed = 0;
		}
		int grant = Math.min(remaining, Math.min(JOB_NODES_PER_TICK, GLOBAL_NODES_PER_TICK - budgetUsed));
		budgetUsed += grant;
		return grant;
	}

	static boolean inReach(ServerPlayer player, BlockPos origin, BlockPos cell) {
		return origin.distSqr(cell) <= DISTANCE_SQUARED && player.distanceToSqr(Vec3.atCenterOf(cell)) <= DISTANCE_SQUARED;
	}

	private static final class Work implements BlockBreaker.Plan {
		private final PowerContext context;
		private final Discovery found;
		private final TunnelRoute route;
		private final long expires;
		private BlockBreaker.@Nullable Target pending;
		private @Nullable Message result;
		private int usedNodes;
		private ManaService.@Nullable Payment payment;
		private boolean opened;

		Work(PowerContext context, Discovery found, BlockPos start) {
			this.context = context;
			this.found = found;
			this.route = new TunnelRoute(context.player(), start, found.endpoint().vein().pos());
			this.expires = found.level().getGameTime() + WORK_TICKS;
		}

		private boolean expired() {
			return found.level().getGameTime() >= expires;
		}

		private boolean valid(BlockBreaker.Job job) {
			Active active = WORK.get(job.player());
			if (active == null || active.job() != job || expired() || !holds(job.player(), found)
				|| !oreAvailable(job.player(), found) || !inReach(job.player(), route.origin(), found.endpoint().vein().pos())) {
				result = Message.TARGET;
				return false;
			}
			if (!route.prefixOpen()) {
				result = Message.BLOCKED;
				return false;
			}
			return true;
		}

		@Override
		public @Nullable List<BlockBreaker.Target> next(BlockBreaker.Job job) {
			if (!valid(job)) return null;
			if (pending != null) {
				// BlockBreaker may skip a stale state, lost reach or permission without calling before.
				if (!PathCrawler.isAir(job.level(), pending.pos())) route.avoid(pending.pos());
				else route.replan();
				pending = null;
			}
			if (route.needsPlan()) {
				int allowance = takePlanningBudget(job.level(), MAX_NODES - usedNodes);
				usedNodes += route.plan(allowance);
				if (route.failed() || route.needsPlan() && usedNodes >= MAX_NODES) return finish(Message.BLOCKED);
				if (route.needsPlan()) return List.of();
			}
			if (route.arrived()) return finish(Message.DONE);
			var step = route.liveStep();
			if (step == null) {
				route.replan();
				return List.of();
			}
			if (step.isEmpty()) {
				route.advance();
				return List.of();
			}
			BlockPos cell = step.getFirst();
			BlockState state = PathCrawler.loadedBlock(job.level(), cell);
			if (state == null) {
				route.replan();
				return List.of();
			}
			pending = new BlockBreaker.Target(cell, state);
			return List.of(pending);
		}

		private @Nullable List<BlockBreaker.Target> finish(Message message) {
			result = message;
			return null;
		}

		@Override
		public BlockBreaker.Verdict before(BlockBreaker.Job job, BlockBreaker.Target target) {
			if (!valid(job)) return BlockBreaker.Verdict.STOP;
			var step = route.liveStep();
			if (step == null || !step.contains(target.pos())) {
				route.replan();
				pending = null;
				return BlockBreaker.Verdict.SKIP;
			}
			int cost = ManaService.cost(context);
			payment = ManaService.shortfall(job.player(), context.grant(), cost) == null
				? ManaService.payPower(job.player(), cost * 100, POWER) : null;
			if (payment == null) {
				result = Message.ETHER;
				return BlockBreaker.Verdict.STOP;
			}
			return BlockBreaker.Verdict.BREAK;
		}

		@Override
		public void broken(BlockBreaker.Job job, BlockBreaker.Target target) {
			if (!opened) {
				opened = true;
				SensitivePulses.committed(job.player(), job.level(), Vec3.atCenterOf(target.pos()), payment.total() / 100);
			}
			payment = null;
			pending = null;
		}

		@Override
		public void refused(BlockBreaker.Job job, BlockBreaker.Target target) {
			if (payment != null) ManaService.refund(job.player(), payment, POWER);
			payment = null;
			pending = null;
			route.avoid(target.pos());
		}

		@Override
		public void ended(BlockBreaker.Job job, BlockBreaker.End how) {
			WORK.remove(job.player(), new Active(job, this));
			if (how != BlockBreaker.End.GONE) {
				Feedback feedback = switch (result == null ? Message.BLOCKED : result) {
					case DONE -> Feedback.DONE;
					case ETHER -> Feedback.EMPTY;
					case BLOCKED, TARGET -> Feedback.STOPPED;
				};
				feedback.show(job.player());
			}
		}
	}
}
