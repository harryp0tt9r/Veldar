package dev.veldar.rumble;

import java.util.ArrayList;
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
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;
import dev.veldar.block.Columns;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.item.VeldarTags;
import dev.veldar.mana.ManaService;
import dev.veldar.net.EarthworksAreaRequestPayload;
import dev.veldar.net.EarthworksAreaViewPayload;
import dev.veldar.net.EarthworksPreviewPayload;
import dev.veldar.power.EffectResult;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerEffect;
import dev.veldar.power.PowerEffects;
import dev.veldar.power.PowerSlot;
import dev.veldar.protect.Protection;
import dev.veldar.sign.SignService;

/** Stage-II shovel work: preview the chosen area and commit only the cells the player saw. */
public final class Earthworks implements PowerEffect {
	public static final Identifier POWER = Veldar.id("earthworks");
	private static final int PREVIEW_TICKS = 100;
	private static final List<Integer> SIDES = List.of(0, -1, 1);
	private static final Map<ServerPlayer, Preview> PREVIEWS = new HashMap<>();

	private record Aim(BlockPos anchor, Direction face, Direction outward) {
		static Aim of(ServerPlayer player, BlockHitResult hit) {
			Direction face = hit.getDirection();
			return new Aim(hit.getBlockPos(), face, face == Direction.UP ? Trench.facing(player) : face);
		}
	}

	private record Preview(ServerLevel level, UUID instance, Aim aim, EarthworksArea area, ItemStack material, List<BlockPos> cells, long expires,
			UUID id, boolean seen) {
		boolean holds(ServerPlayer player) {
			if (player.level() != level || !player.isAlive() || player.isRemoved() || player.isSpectator()
				|| level.getGameTime() >= expires || !ItemStack.isSameItemSameComponents(material, player.getOffhandItem())) return false;
			var entry = LoadoutService.sounding(player, POWER);
			return entry != null && instance.equals(entry.instance());
		}

		Preview acknowledged() {
			return new Preview(level, instance, aim, area, material, cells, expires, id, true);
		}
	}

	private Earthworks() {
	}

	public static void init() {
		PowerEffects.register(POWER, new Earthworks());
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			var previews = PREVIEWS.entrySet().iterator();
			while (previews.hasNext()) {
				var entry = previews.next();
				if (entry.getValue().holds(entry.getKey())) continue;
				previews.remove();
				clear(entry.getKey(), entry.getValue());
			}
		});
		ServerPlayerEvents.LEAVE.register(PREVIEWS::remove);
		ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, player, alive) -> cancel(oldPlayer));
		ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, origin, destination) -> cancel(player));
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> PREVIEWS.clear());
	}

	public static void previewSeen(ServerPlayer player, UUID id) {
		Preview preview = PREVIEWS.get(player);
		if (preview != null && !preview.seen() && preview.id().equals(id) && preview.holds(player)) {
			PREVIEWS.put(player, preview.acknowledged());
		}
	}

	public static EarthworksAreaViewPayload configure(ServerPlayer player, EarthworksAreaRequestPayload request) {
		EarthworksArea current = player.getAttachedOrElse(VeldarAttachments.EARTHWORKS_AREA, EarthworksArea.STRIP);
		var entry = LoadoutService.sounding(player, POWER);
		boolean allowed = player.isAlive() && !player.isRemoved() && !player.isSpectator() && entry != null
			&& entry.slot() == PowerSlot.MAINHAND && entry.instance().equals(request.instance());
		EarthworksArea selected = request.area().isEmpty() ? current : EarthworksArea.CODEC.byName(request.area().get());
		if (!allowed || selected == null) return new EarthworksAreaViewPayload(request.requestId(), current.getSerializedName(), false);
		if (selected != current) {
			if (selected == EarthworksArea.STRIP) player.removeAttached(VeldarAttachments.EARTHWORKS_AREA);
			else player.setAttached(VeldarAttachments.EARTHWORKS_AREA, selected);
			cancel(player);
		}
		return new EarthworksAreaViewPayload(request.requestId(), selected.getSerializedName(), true);
	}

	@Override
	public boolean managesPrice() {
		return true;
	}

	@Override
	public boolean showsPressSign() {
		return true;
	}

	@Override
	public EffectResult apply(PowerContext ctx) {
		ServerPlayer player = ctx.player();
		Contour.cancel(player);
		if (!ServerPlayNetworking.canSend(player, EarthworksPreviewPayload.TYPE)) return EffectResult.refused();
		if (player.isShiftKeyDown()) {
			cancel(player);
			return EffectResult.pending();
		}
		ServerLevel level = player.level();
		ArtifactData artifact = Artifacts.data(ctx.stack());
		ItemStack offhand = player.getOffhandItem();
		BlockHitResult hit = aim(player);
		if (artifact == null || !player.mayBuild() || !(offhand.getItem() instanceof BlockItem item)
			|| Protection.isArtifact(offhand) || Protection.needsKeeping(offhand)
			|| hit == null || hit.isInside() || hit.getDirection() == Direction.DOWN) {
			cancel(player);
			return EffectResult.refused();
		}
		BlockState ground = item.getBlock().defaultBlockState();
		Aim aim = Aim.of(player, hit);
		if (!ground.is(VeldarTags.EARTHWORKS_GROUND) || !item.getBlock().isEnabled(level.enabledFeatures())
			|| !allowedAnchor(level, player, aim)) {
			cancel(player);
			return EffectResult.refused();
		}

		EarthworksArea area = ServerPlayNetworking.canSend(player, EarthworksAreaViewPayload.TYPE)
			? player.getAttachedOrElse(VeldarAttachments.EARTHWORKS_AREA, EarthworksArea.STRIP) : EarthworksArea.STRIP;
		int unit = player.isCreative() ? 0 : ManaService.cost(ctx);
		List<BlockPos> cells = cells(level, player, aim, ground, area, capacity(ctx, unit));
		Preview prior = PREVIEWS.get(player);
		if (prior == null || !prior.holds(player) || !prior.instance().equals(artifact.instance()) || !prior.aim().equals(aim)
			|| prior.area() != area || !prior.cells().containsAll(cells)) {
			if (cells.isEmpty()) {
				cancel(player);
				return EffectResult.refused();
			}
			var preview = new Preview(level, artifact.instance(), aim, area, offhand.copyWithCount(1), cells,
				level.getGameTime() + PREVIEW_TICKS, UUID.randomUUID(), false);
			PREVIEWS.put(player, preview);
			send(player, preview, PREVIEW_TICKS);
			SignService.set(player, POWER, PREVIEW_TICKS, PREVIEW_TICKS, cells.size());
			return EffectResult.pending();
		}
		if (!prior.seen()) return EffectResult.pending();

		// Remove before invoking extension hooks. Another press can only start a new preview.
		cancel(player);
		if (cells.isEmpty()
			|| UseBlockCallback.EVENT.invoker().interact(player, level, InteractionHand.OFF_HAND, hit) != InteractionResult.PASS) {
			return EffectResult.refused();
		}
		boolean placed = false;
		for (BlockPos pos : cells) {
			if (!prior.holds(player) || !player.mayBuild() || !allowedAnchor(level, player, aim)
				|| (unit > 0 && ManaService.shortfall(player, ctx.grant(), unit) != null)) break;
			placed |= place(ctx, pos, item, ground, prior, unit);
		}
		return placed ? EffectResult.success() : EffectResult.refused();
	}

	private static boolean place(PowerContext ctx, BlockPos pos, BlockItem item, BlockState ground, Preview preview, int unit) {
		ServerPlayer player = ctx.player();
		ServerLevel level = player.level();
		BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(pos), preview.aim().face(), pos, false);
		if (!allowedCell(level, player, pos, ground)
			|| UseBlockCallback.EVENT.invoker().interact(player, level, InteractionHand.OFF_HAND, hit) != InteractionResult.PASS
			|| !preview.holds(player) || !player.mayBuild() || !allowedAnchor(level, player, preview.aim())
			|| !allowedCell(level, player, pos, ground) || (unit > 0 && ManaService.shortfall(player, ctx.grant(), unit) != null)) return false;
		ItemStack material = player.getOffhandItem();
		BlockPlaceContext placement = new BlockPlaceContext(player, InteractionHand.OFF_HAND, material, hit);
		if (!pos.equals(placement.getClickedPos())) return false;
		var payment = ManaService.payPower(player, unit * 100, POWER);
		if (payment == null) return false;
		int count = material.getCount();
		boolean installed = false;
		try {
			InteractionResult result = material.useOn(placement);
			installed = result.consumesAction() && loaded(level, pos) && level.getBlockState(pos).is(item.getBlock());
			return installed;
		} finally {
			if (!installed) {
				// Vanilla consumes on a successful placement return even if a neighbour update replaced the block.
				if (!player.isCreative() && material.getCount() < count) material.setCount(count);
				ManaService.refund(player, payment, POWER);
			}
		}
	}

	private static int capacity(PowerContext ctx, int unit) {
		ServerPlayer player = ctx.player();
		if (player.isCreative()) return EarthworksArea.MAX_CELLS;
		int supply = player.getOffhandItem().getCount();
		if (unit == 0) return supply;
		ManaService.Shortfall shortfall = ManaService.shortfall(player, ctx.grant(), unit);
		if (shortfall != null) return 0;
		ManaService.Remainder remainder = ManaService.remainder(player);
		int floor = remainder == null ? 0 : ManaService.remainderFloor(player, remainder, unit * 100);
		return Math.min(supply, (ManaService.powerCenti(player) - floor) / (unit * 100));
	}

	private static List<BlockPos> cells(ServerLevel level, ServerPlayer player, Aim aim, BlockState ground, EarthworksArea area, int limit) {
		List<BlockPos> cells = new ArrayList<>(area.width() * area.length());
		BlockPos first = aim.anchor().relative(aim.face());
		Direction right = aim.outward().getClockWise();
		for (int row = 0; row < area.length(); row++) {
			for (int side : SIDES.subList(0, area.width())) {
				if (cells.size() >= limit) return List.copyOf(cells);
				BlockPos pos = first.relative(aim.outward(), row).relative(right, side);
				if (allowedCell(level, player, pos, ground)) cells.add(pos);
			}
		}
		return List.copyOf(cells);
	}

	private static boolean loaded(ServerLevel level, BlockPos pos) {
		return level.isInsideBuildHeight(pos.getY()) && level.hasChunkAt(pos);
	}

	private static boolean allowedAnchor(ServerLevel level, ServerPlayer player, Aim aim) {
		BlockPos pos = aim.anchor();
		if (!loaded(level, pos)) return false;
		BlockState state = level.getBlockState(pos);
		return state.isFaceSturdy(level, pos, aim.face()) && Columns.protect(level, player, pos, state) == null;
	}

	private static boolean allowedCell(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState ground) {
		if (!loaded(level, pos)) return false;
		BlockState state = level.getBlockState(pos);
		return state.isAir() && state.getFluidState().isEmpty() && Columns.protect(level, player, pos, state) == null
			&& level.isUnobstructed(null, ground.getCollisionShape(level, pos).move(pos));
	}

	/** Server-side aim stops where the ray would enter an unloaded chunk. */
	static @Nullable BlockHitResult aim(ServerPlayer player) {
		ServerLevel level = player.level();
		Vec3 from = player.getEyePosition();
		Vec3 to = from.add(player.getViewVector(1.0F).scale(player.blockInteractionRange()));
		ClipContext context = new ClipContext(from, to, ClipContext.Block.OUTLINE, ClipContext.Fluid.ANY, player);
		BlockHitResult miss = BlockHitResult.miss(to, Direction.getApproximateNearest(from.x - to.x, from.y - to.y, from.z - to.z), BlockPos.containing(to));
		BlockHitResult hit = BlockGetter.traverseBlocks(from, to, context, (clip, pos) -> {
			if (!level.hasChunkAt(pos)) return miss;
			BlockState state = level.getBlockState(pos);
			BlockHitResult solid = level.clipWithInteractionOverride(from, to, pos, clip.getBlockShape(state, level, pos), state);
			BlockHitResult fluid = clip.getFluidShape(state.getFluidState(), level, pos).clip(from, to, pos);
			if (solid == null) return fluid;
			return fluid != null && fluid.getLocation().distanceToSqr(from) < solid.getLocation().distanceToSqr(from) ? fluid : solid;
		}, clip -> miss);
		return hit.getType() == HitResult.Type.BLOCK ? hit : null;
	}

	static void cancel(ServerPlayer player) {
		Preview prior = PREVIEWS.remove(player);
		if (prior != null) clear(player, prior);
	}

	private static void clear(ServerPlayer player, Preview prior) {
		SignService.remove(player, POWER);
		send(player, prior, 0);
	}

	private static void send(ServerPlayer player, Preview preview, int ticks) {
		if (!player.hasDisconnected() && ServerPlayNetworking.canSend(player, EarthworksPreviewPayload.TYPE)) {
			List<BlockPos> cells = ticks == 0 ? List.of() : preview.cells();
			ServerPlayNetworking.send(player, new EarthworksPreviewPayload(preview.level().dimension().identifier(), preview.id(), cells, ticks));
		}
	}
}
