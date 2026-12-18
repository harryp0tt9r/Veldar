package dev.veldar.serpent;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;
import dev.veldar.block.BlockBreaker;
import dev.veldar.block.Columns;
import dev.veldar.block.PlacedBlocks;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.sensitive.SensitivePulses;
import dev.veldar.item.VeldarTags;
import dev.veldar.mana.ManaService;
import dev.veldar.path.PathCrawler;
import dev.veldar.power.EffectResult;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerEffect;
import dev.veldar.power.PowerEffects;
import dev.veldar.scheduler.VeldarScheduler;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignService;
import dev.veldar.serpent.BindweedSearch.Endpoint;

public final class VeinWindow implements PowerEffect {
	public static final Identifier POWER = Veldar.id("wary");
	private static final Identifier READY = POWER.withSuffix("_ready");
	private static final Identifier OPENED = POWER.withSuffix("_opened");
	private static final int TTL = 240;
	static final List<Block> NATURAL_WALL = List.of(Blocks.STONE, Blocks.DEEPSLATE, Blocks.TUFF,
		Blocks.GRANITE, Blocks.ANDESITE, Blocks.DIORITE, Blocks.NETHERRACK);
	private static final Map<ServerPlayer, Discovery> FOUND = new HashMap<>();

	private record Discovery(ServerLevel level, UUID pickaxe, Endpoint endpoint, long end) {
	}

	private VeinWindow() {
	}

	public static void init() {
		PowerEffects.register(POWER, new VeinWindow());
		ServerPlayerEvents.LEAVE.register(VeinWindow::forget);
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> FOUND.clear());
		VeldarScheduler.every(10, "vein window", server -> FOUND.entrySet().removeIf(entry -> {
			ServerPlayer player = entry.getKey();
			Discovery found = entry.getValue();
			if (holding(player, found)) return false;
			SignService.remove(player, READY);
			return true;
		}));
	}

	static void remember(PowerContext context, Endpoint target) {
		ServerPlayer player = context.player();
		ArtifactData artifact = Artifacts.data(context.stack());
		if (artifact == null || target.exposed() || wallFace(target) == null || LoadoutService.sounding(player, POWER) == null) return;
		ServerLevel level = player.level();
		Discovery found = new Discovery(level, artifact.instance(), target, level.getGameTime() + TTL);
		if (wall(player, found) == null) return;
		FOUND.put(player, found);
		SignService.set(player, READY, TTL, TTL, Sign.NO_NUMBER);
	}

	static void forget(ServerPlayer player) {
		if (FOUND.remove(player) != null) SignService.remove(player, READY);
	}

	@Override
	public boolean showsPressSign() {
		return true;
	}

	@Override
	public boolean managesPrice() {
		return true;
	}

	@Override
	public EffectResult apply(PowerContext ctx) {
		ServerPlayer player = ctx.player();
		Discovery found = FOUND.get(player);
		if (found == null || !holding(player, found) || !aimed(player, found.endpoint())) return EffectResult.refused();
		BlockState state = wall(player, found);
		if (state == null || !BlockBreaker.jobsOf(player).isEmpty()) return EffectResult.refused();
		Endpoint endpoint = found.endpoint();
		int cost = ManaService.cost(ctx);
		if (ManaService.shortfall(player, ctx.grant(), cost) != null) return EffectResult.refused();
		BlockBreaker.submit(player, found.pickaxe(), 0, 1, new BlockBreaker.Plan() {
			private boolean paid;
			private boolean opened;

			@Override
			public List<BlockBreaker.Target> next(BlockBreaker.Job job) {
				job.last();
				return List.of(new BlockBreaker.Target(endpoint.face(), state));
			}

			@Override
			public BlockBreaker.Verdict before(BlockBreaker.Job job, BlockBreaker.Target target) {
				if (FOUND.get(player) != found || !holding(player, found) || !aimed(player, endpoint) || wall(player, found) == null
					|| !CooldownService.ready(player, POWER) || ManaService.shortfall(player, ctx.grant(), cost) != null) {
					return BlockBreaker.Verdict.STOP;
				}
				paid = ManaService.spend(player, cost * 100, POWER);
				return paid ? BlockBreaker.Verdict.BREAK : BlockBreaker.Verdict.STOP;
			}

			@Override
			public void broken(BlockBreaker.Job job, BlockBreaker.Target target) {
				opened = true;
				forget(player);
				CooldownService.start(ctx);
				SensitivePulses.committed(player, job.level(), Vec3.atCenterOf(target.pos()), cost);
				SignService.set(player, OPENED, 45, 45, Sign.NO_NUMBER);
			}

			@Override
			public void refused(BlockBreaker.Job job, BlockBreaker.Target target) {
				if (paid) ManaService.refund(player, cost * 100, POWER);
			}

			@Override
			public void ended(BlockBreaker.Job job, BlockBreaker.End how) {
				if (!opened && how != BlockBreaker.End.GONE) SignService.set(player, POWER.withSuffix("_refused"), 40, 40, Sign.NO_NUMBER);
			}
		});
		return EffectResult.pending();
	}

	private static boolean holding(ServerPlayer player, Discovery found) {
		if (found.level() != player.level() || !player.isAlive() || player.isRemoved() || player.isSpectator()
			|| found.end() <= found.level().getGameTime()) return false;
		var pickaxe = LoadoutService.sounding(player, POWER);
		return pickaxe != null && found.pickaxe().equals(pickaxe.instance());
	}

	private static @Nullable Direction wallFace(Endpoint endpoint) {
		for (Direction face : Direction.values()) {
			if (endpoint.face().relative(face).equals(endpoint.air())
				&& endpoint.face().relative(face.getOpposite()).equals(endpoint.vein().pos())) return face;
		}
		return null;
	}

	private static @Nullable BlockState wall(ServerPlayer player, Discovery found) {
		ServerLevel level = found.level();
		Endpoint endpoint = found.endpoint();
		BlockPos block = endpoint.face();
		BlockState state = PathCrawler.loadedBlock(level, block);
		BlockPos orePos = endpoint.vein().pos();
		BlockState ore = PathCrawler.loadedBlock(level, orePos);
		if (state == null || ore == null || !NATURAL_WALL.contains(state.getBlock()) || !endpoint.vein().kind().matches(ore)
			|| !PathCrawler.isAir(level, endpoint.air()) || PlacedBlocks.contains(level, block)
			|| Columns.protectLoaded(level, player, block, state) != null || Columns.protectLoaded(level, player, orePos, ore) != null) return null;
		for (Direction side : Direction.values()) {
			BlockPos near = block.relative(side);
			BlockState adjacent = PathCrawler.loadedBlock(level, near);
			if (adjacent == null || side == Direction.UP && adjacent.getBlock() instanceof FallingBlock
				|| !adjacent.getFluidState().isEmpty() || adjacent.hasBlockEntity()
				|| adjacent.is(VeldarTags.TRENCH_BUILT) || PlacedBlocks.contains(level, near)) return null;
		}
		return state;
	}

	private static boolean aimed(ServerPlayer player, Endpoint endpoint) {
		Direction face = wallFace(endpoint);
		if (face == null) return false;
		Vec3 from = player.getEyePosition();
		Vec3 to = from.add(player.getLookAngle().scale(Math.min(5, player.blockInteractionRange())));
		var ray = new net.minecraft.world.phys.AABB(from, to);
		ServerLevel level = player.level();
		if (!level.hasChunksAt(BlockPos.containing(ray.minX, ray.minY, ray.minZ), BlockPos.containing(ray.maxX, ray.maxY, ray.maxZ))) return false;
		BlockHitResult hit = level.clipIncludingBorder(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, player));
		return hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(endpoint.face()) && hit.getDirection() == face;
	}
}
