package dev.veldar.rumble;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;
import dev.veldar.block.BlockBreaker;
import dev.veldar.block.Columns;
import dev.veldar.block.PlacedBlocks;
import dev.veldar.combat.CombatClock;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.sensitive.SensitivePulses;
import dev.veldar.item.VeldarTags;
import dev.veldar.mana.ManaService;
import dev.veldar.net.ContourPreviewPayload;
import dev.veldar.power.EffectResult;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerEffect;
import dev.veldar.power.PowerEffects;
import dev.veldar.protect.Protection;
import dev.veldar.scheduler.VeldarScheduler;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignService;

public final class Contour implements PowerEffect {
	public static final Identifier POWER = Veldar.id("radunitsa");
	private static final Identifier DONE = POWER.withSuffix("_done");
	private static final int TTL = 100;
	private static final int JOBS_PER_TICK = 4;
	private static final Map<ServerPlayer, Preview> PREVIEWS = new HashMap<>();
	private static int tick;
	private static int accepted;

	private record Edit(BlockPos pos, BlockState state, BlockState support, boolean fill) {
	}

	private static final class Preview {
		final ServerLevel level;
		final UUID instance;
		final UUID id = UUID.randomUUID();
		final BlockPos anchor;
		final List<Edit> work;
		final ItemStack material;
		final long end;
		boolean seen;

		Preview(ServerLevel level, UUID instance, BlockPos anchor, List<Edit> work, ItemStack material) {
			this.level = level;
			this.instance = instance;
			this.anchor = anchor;
			this.work = work;
			this.material = material.copyWithCount(1);
			this.end = level.getGameTime() + TTL;
		}

		boolean valid(ServerPlayer player) {
			return sameTool(player) && ItemStack.isSameItemSameComponents(material, player.getOffhandItem());
		}

		boolean sameTool(ServerPlayer player) {
			if (!player.isAlive() || player.isRemoved() || player.isSpectator() || !player.mayBuild() || player.level() != level
				|| CombatClock.inCombat(player) || level.getGameTime() >= end) return false;
			var entry = LoadoutService.sounding(player, POWER);
			return entry != null && entry.instance().equals(instance);
		}
	}

	private Contour() {
	}

	public static void init() {
		PowerEffects.register(POWER, new Contour());
		ServerPlayerEvents.LEAVE.register(PREVIEWS::remove);
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
			PREVIEWS.clear();
			accepted = 0;
		});
		VeldarScheduler.every(1, "contour preview", server -> PREVIEWS.entrySet().removeIf(entry -> {
			if (entry.getValue().valid(entry.getKey())) return false;
			clear(entry.getKey(), entry.getValue());
			return true;
		}));
	}

	public static void previewSeen(ServerPlayer player, UUID id) {
		Preview preview = PREVIEWS.get(player);
		if (preview != null && preview.id.equals(id) && preview.valid(player)) preview.seen = true;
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
	public boolean freeUse(PowerContext ctx) {
		return ctx.player().isShiftKeyDown();
	}

	@Override
	public EffectResult apply(PowerContext ctx) {
		ServerPlayer player = ctx.player();
		Earthworks.cancel(player);
		Preview old = PREVIEWS.get(player);
		if (freeUse(ctx)) {
			cancel(player);
			return EffectResult.success();
		}
		if (!ServerPlayNetworking.canSend(player, ContourPreviewPayload.TYPE) || !player.mayBuild()) return EffectResult.refused();
		ServerLevel level = player.level();
		ArtifactData tool = Artifacts.data(ctx.stack());
		BlockHitResult hit = Earthworks.aim(player);
		if (tool == null || hit == null || hit.isInside() || hit.getDirection() != Direction.UP) {
			cancel(player);
			return EffectResult.refused();
		}
		BlockPos base = hit.getBlockPos();
		if (!validAnchor(player, base)) {
			cancel(player);
			return EffectResult.refused();
		}
		ItemStack material = player.getOffhandItem();
		List<Edit> work = plan(player, base, material);
		if (work.isEmpty()) {
			cancel(player);
			return EffectResult.refused();
		}
		if (old == null || !old.valid(player) || !old.anchor.equals(base) || !old.work.equals(work)) {
			cancel(player);
			Preview next = new Preview(level, tool.instance(), base, work, material);
			PREVIEWS.put(player, next);
			send(player, next, TTL);
			SignService.set(player, POWER, TTL, TTL, work.size());
			return EffectResult.pending();
		}
		if (!old.seen) return EffectResult.pending();
		if (!BlockBreaker.jobsOf(player).isEmpty()) return EffectResult.refused();
		int now = level.getServer().getTickCount();
		if (now != tick) {
			tick = now;
			accepted = 0;
		}
		if (accepted >= JOBS_PER_TICK) return EffectResult.refused();
		int cost = ManaService.cost(ctx);
		if (ManaService.shortfall(player, ctx.grant(), cost) != null) return EffectResult.refused();
		accepted++;
		cancel(player);
		schedule(ctx, old, cost);
		return EffectResult.pending();
	}

	private static void schedule(PowerContext ctx, Preview preview, int cost) {
		ServerPlayer player = ctx.player();
		BlockBreaker.submit(player, preview.instance, 0, 1, new BlockBreaker.Plan() {
			private boolean paid;
			private int changed;

			@Override
			public List<BlockBreaker.Target> next(BlockBreaker.Job job) {
				job.last();
				if (!preview.valid(player) || !validAnchor(player, preview.anchor)
					|| !preview.work.equals(plan(player, preview.anchor, player.getOffhandItem()))
					|| !CooldownService.ready(player, POWER) || ManaService.shortfall(player, ctx.grant(), cost) != null
					|| !ManaService.spend(player, cost * 100, POWER)) return List.of();
				paid = true;
				// Validate the whole plan before the first edit. Each placement still passes the normal item-use hooks.
				for (Edit edit : preview.work) {
					if (edit.fill() && place(player, preview, edit)) changed++;
				}
				return preview.work.stream().filter(edit -> !edit.fill())
					.map(edit -> new BlockBreaker.Target(edit.pos(), edit.state())).toList();
			}

			@Override
			public BlockBreaker.Verdict before(BlockBreaker.Job job, BlockBreaker.Target target) {
				if (!preview.sameTool(player) || !validAnchor(player, preview.anchor)) return BlockBreaker.Verdict.STOP;
				return cut(player, target.pos(), target.state()) ? BlockBreaker.Verdict.BREAK : BlockBreaker.Verdict.SKIP;
			}

			@Override
			public void broken(BlockBreaker.Job job, BlockBreaker.Target target) {
				changed++;
			}

			@Override
			public void ended(BlockBreaker.Job job, BlockBreaker.End how) {
				if (changed == 0) {
					if (paid) ManaService.refund(player, cost * 100, POWER);
					if (how != BlockBreaker.End.GONE) SignService.set(player, POWER.withSuffix("_refused"), 40, 40, Sign.NO_NUMBER);
				} else {
					CooldownService.start(ctx);
					SensitivePulses.committed(player, preview.level, Vec3.atCenterOf(preview.anchor), cost);
					SignService.set(player, DONE, 50, 50, changed);
				}
			}
		});
	}

	private static List<Edit> plan(ServerPlayer player, BlockPos anchor, ItemStack material) {
		ServerLevel level = player.level();
		int supply = player.isCreative() ? ContourPreviewPayload.LIMIT : material.getCount();
		if (ground(player, material) == null) supply = 0;
		List<Edit> work = new ArrayList<>(ContourPreviewPayload.LIMIT);
		for (int z = -1; z <= 1; z++) {
			for (int x = -1; x <= 1; x++) {
				BlockPos desired = anchor.offset(x, 0, z);
				BlockPos above = desired.above();
				if (!loaded(level, above.above()) || !loaded(level, desired.below())) continue;
				BlockState at = level.getBlockState(desired);
				BlockState high = level.getBlockState(above);
				if (cut(player, above, high)) {
					work.add(new Edit(above, high, at, false));
					continue;
				}
				if (supply > 0 && high.isAir() && fill(player, desired, material)) {
					work.add(new Edit(desired, at, level.getBlockState(desired.below()), true));
					supply--;
				}
			}
		}
		return List.copyOf(work);
	}

	private static boolean cut(ServerPlayer player, BlockPos pos, BlockState state) {
		ServerLevel level = player.level();
		BlockPos support = pos.below();
		if (!loaded(level, pos.above()) || !loaded(level, support) || !state.is(VeldarTags.EARTHWORKS_GROUND)
			|| !level.getBlockState(pos.above()).isAir() || PlacedBlocks.contains(level, pos) || !safe(level, player, pos, state)
			|| !level.getBlockState(support).isFaceSturdy(level, support, Direction.UP) || !clearOfPeople(level, pos, 1)) return false;
		for (Direction side : Direction.Plane.HORIZONTAL) {
			BlockPos next = pos.relative(side);
			if (!loaded(level, next)) return false;
			BlockState neighbor = level.getBlockState(next);
			if (neighbor.hasBlockEntity() || !neighbor.getFluidState().isEmpty() || neighbor.is(VeldarTags.TRENCH_BUILT)
				|| PlacedBlocks.contains(level, next)) return false;
		}
		return true;
	}

	private static boolean fill(ServerPlayer player, BlockPos pos, ItemStack material) {
		ServerLevel level = player.level();
		BlockPos below = pos.below();
		if (!loaded(level, pos) || !loaded(level, below) || !loaded(level, pos.above())) return false;
		BlockState state = level.getBlockState(pos);
		return ground(player, material) != null && state.isAir() && level.getBlockState(pos.above()).isAir()
			&& level.getBlockState(below).isFaceSturdy(level, below, Direction.UP)
			&& safe(level, player, pos, state) && clearOfPeople(level, pos, 0);
	}

	private static BlockItem ground(ServerPlayer player, ItemStack stack) {
		return stack.getItem() instanceof BlockItem item && item.getBlock().defaultBlockState().is(VeldarTags.EARTHWORKS_GROUND)
			&& item.getBlock().isEnabled(player.level().enabledFeatures()) && !Protection.isArtifact(stack)
			&& !Protection.needsKeeping(stack) ? item : null;
	}

	private static boolean place(ServerPlayer player, Preview preview, Edit edit) {
		ServerLevel level = player.level();
		BlockPos pos = edit.pos();
		if (!canPlace(player, preview, edit, player.getOffhandItem())) return false;
		BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
		if (UseBlockCallback.EVENT.invoker().interact(player, level, InteractionHand.OFF_HAND, hit) != InteractionResult.PASS) return false;

		// An interaction hook may have replaced the hand stack with an equal copy.
		ItemStack current = player.getOffhandItem();
		BlockItem item = ground(player, current);
		if (item == null || !canPlace(player, preview, edit, current)) return false;
		BlockPlaceContext context = new BlockPlaceContext(player, InteractionHand.OFF_HAND, current, hit);
		if (!pos.equals(context.getClickedPos())) return false;
		int quantity = current.getCount();
		InteractionResult result = current.useOn(context);
		boolean placed = result.consumesAction() && level.getBlockState(pos).is(item.getBlock());
		if (!placed && !player.isCreative() && current.getCount() < quantity) current.setCount(quantity);
		return placed;
	}

	private static boolean canPlace(ServerPlayer player, Preview preview, Edit edit, ItemStack material) {
		return preview.sameTool(player) && validAnchor(player, preview.anchor)
			&& ItemStack.isSameItemSameComponents(preview.material, material) && fill(player, edit.pos(), material)
			&& preview.level.getBlockState(edit.pos().below()).equals(edit.support());
	}

	private static boolean validAnchor(ServerPlayer player, BlockPos anchor) {
		ServerLevel level = player.level();
		double reach = player.blockInteractionRange();
		if (new AABB(anchor).distanceToSqr(player.getEyePosition()) > reach * reach || !loaded(level, anchor)) return false;
		BlockState state = level.getBlockState(anchor);
		return state.isFaceSturdy(level, anchor, Direction.UP) && safe(level, player, anchor, state);
	}

	private static boolean clearOfPeople(ServerLevel level, BlockPos pos, int extraHeight) {
		AABB box = AABB.encapsulatingFullBlocks(pos, pos.above(extraHeight));
		return level.getEntitiesOfClass(LivingEntity.class, box, entity -> !entity.isSpectator() && entity.isAlive()).isEmpty();
	}

	private static boolean safe(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState state) {
		return loaded(level, pos) && Columns.protect(level, player, pos, state) == null;
	}

	private static boolean loaded(ServerLevel level, BlockPos pos) {
		return level.isInsideBuildHeight(pos.getY()) && level.hasChunkAt(pos);
	}

	static void cancel(ServerPlayer player) {
		Preview old = PREVIEWS.remove(player);
		if (old != null) clear(player, old);
	}

	private static void clear(ServerPlayer player, Preview preview) {
		SignService.remove(player, POWER);
		send(player, preview, 0);
	}

	private static void send(ServerPlayer player, Preview preview, int ticks) {
		if (player.hasDisconnected() || !ServerPlayNetworking.canSend(player, ContourPreviewPayload.TYPE)) return;
		List<BlockPos> cuts = ticks == 0 ? List.of() : preview.work.stream().filter(edit -> !edit.fill()).map(Edit::pos).toList();
		List<BlockPos> fills = ticks == 0 ? List.of() : preview.work.stream().filter(Edit::fill).map(Edit::pos).toList();
		ServerPlayNetworking.send(player, new ContourPreviewPayload(preview.level.dimension().identifier(), preview.id, cuts, fills, ticks));
	}
}
