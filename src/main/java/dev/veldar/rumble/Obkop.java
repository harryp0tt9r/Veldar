package dev.veldar.rumble;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;

import eu.pb4.graves.GravesApi;
import eu.pb4.graves.grave.Grave;
import eu.pb4.graves.grave.GraveState;

import dev.veldar.Veldar;
import dev.veldar.block.BlockBreaker;
import dev.veldar.block.Columns;
import dev.veldar.grave.ObeliskCorruption;
import dev.veldar.item.VeldarTags;
import dev.veldar.power.Ambience;
import dev.veldar.power.EffectResult;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.Notice;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerEffect;
import dev.veldar.power.PowerEffects;
import dev.veldar.power.PowerSlot;
import dev.veldar.text.Cues;

public final class Obkop implements PowerEffect {
	public static final net.minecraft.resources.Identifier POWER = Veldar.id("obkop");
	private static final int COLUMNS_PER_TICK_LIMIT = 12;
	private static final List<Ring> JOBS = new ArrayList<>();
	private static final List<Gap> GAPS = new ArrayList<>();
	private static final DustParticleOptions DUST = new DustParticleOptions(Trench.SLATE, 1.0F);

	private record Check(Grave grave, Notice refusal) {
	}

	private record Gap(ServerLevel level, BlockPos pos, long expires) {
	}

	private Obkop() {
	}

	public static void init() {
		PowerEffects.register(POWER, new Obkop());
		ServerTickEvents.END_LEVEL_TICK.register(Obkop::tick);
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
			JOBS.clear();
			GAPS.clear();
		});
	}

	private static Check check(PowerContext ctx) {
		ServerPlayer player = ctx.player();
		int reach = Math.round(ctx.power().param("reach", 16));
		Grave grave = nearest(player, reach);
		if (grave == null) return new Check(null, tell("missing"));
		if (grave.getState() == GraveState.MEMORIAL || grave.getPower() == 0) return new Check(grave, tell("memorial"));
		if (grave.getState() != GraveState.ROOTED || !grave.isEngine()) return new Check(grave, tell("inactive", grave.getOwnerName()));
		if (ObeliskCorruption.contained(player.level(), grave)) return new Check(grave, tell("contained"));
		return new Check(grave, null);
	}

	public static boolean available(ServerPlayer player) {
		Grave grave = nearest(player, 16);
		return grave != null && grave.isEngine() && grave.getState() == GraveState.ROOTED && grave.getPower() > 0
			&& !ObeliskCorruption.contained(player.level(), grave);
	}

	private static Grave nearest(ServerPlayer player, int reach) {
		return GravesApi.getGravesNear(player.level().dimension().identifier(), player.getX(), player.getY(), player.getZ(), reach)
			.stream().min(Comparator.comparingDouble(candidate -> ObeliskCorruption.distanceSquared(candidate, player.position()))).orElse(null);
	}

	private static Notice tell(String line, Object... args) {
		return Notice.actionBar(Component.translatable("veldar.obkop." + line, args));
	}

	@Override
	public EffectResult precheck(PowerContext ctx) {
		Check check = check(ctx);
		return check.refusal() == null ? EffectResult.PROCEED : EffectResult.refused(check.refusal());
	}

	@Override
	public EffectResult apply(PowerContext ctx) {
		Check check = check(ctx);
		if (check.refusal() != null) return EffectResult.refused(check.refusal());
		UUID instance = LoadoutService.instanceIn(ctx.player(), PowerSlot.MAINHAND);
		if (instance == null) return EffectResult.refused(Notice.cue(Cues.Cue.REFUSE));
		Grave grave = check.grave();
		ServerLevel level = ctx.player().level();
		int min = Math.max(1, Math.round(ctx.power().param("r_min", 4)));
		int max = Math.min(24, Math.max(min, Math.round(ctx.power().param("r_max", 12))));
		int radius = Math.clamp(ObeliskCorruption.furthest(level, grave) + 3, min, max);
		BlockPos base = grave.getLocation().blockPos();
		List<BlockPos> columns = new ArrayList<>();
		for (int x = -radius - 1; x <= radius + 1; x++) {
			for (int z = -radius - 1; z <= radius + 1; z++) {
				if (Math.max(Math.abs(x), Math.abs(z)) >= radius) columns.add(base.offset(x, -1, z));
			}
		}
		ObeliskCorruption.fence(level, grave, columns);
		int duration = Math.max(1, Math.round(ctx.power().param("dig_ticks", 60)));
		JOBS.add(new Ring(ctx.player(), level, grave, instance, columns, duration));
		Ambience.TRENCH_PRESS.playAt(level, Vec3.atCenterOf(base));
		return EffectResult.success();
	}

	private static void tick(ServerLevel level) {
		for (Iterator<Ring> it = JOBS.iterator(); it.hasNext();) {
			Ring ring = it.next();
			if (ring.level == level && ring.tick()) it.remove();
		}
		long now = level.getGameTime();
		if (now % 20 != 0) return;
		for (Iterator<Gap> it = GAPS.iterator(); it.hasNext();) {
			Gap gap = it.next();
			if (gap.level() != level) continue;
			if (now >= gap.expires()) {
				it.remove();
			} else if (ObeliskCorruption.ticking(level, gap.pos())) {
				if (level.getBlockState(gap.pos()).isAir() && level.getBlockState(gap.pos().below()).isAir()) it.remove();
				else motes(level, gap.pos(), 3);
			}
		}
	}

	private static void motes(ServerLevel level, BlockPos pos, int count) {
		level.sendParticles(DUST, pos.getX() + 0.5, pos.getY() + 1.1, pos.getZ() + 0.5, count, 0.25, 0.1, 0.25, 0);
	}

	private static final class Ring {
		final ServerPlayer player;
		final ServerLevel level;
		final Grave grave;
		final UUID instance;
		final List<BlockPos> columns;
		final int duration;
		int tick;
		int next;
		int skipped;

		Ring(ServerPlayer player, ServerLevel level, Grave grave, UUID instance, List<BlockPos> columns, int duration) {
			this.player = player;
			this.level = level;
			this.grave = grave;
			this.instance = instance;
			this.columns = columns;
			this.duration = duration;
		}

		boolean tick() {
			if (!player.isAlive() || player.isRemoved() || player.isSpectator() || player.level() != level || grave.isRemoved()
				|| !instance.equals(LoadoutService.instanceIn(player, PowerSlot.MAINHAND))) return true;
			tick++;
			int target = Math.min(columns.size(), (int) Math.ceil(columns.size() * (double) tick / duration));
			target = Math.min(target, next + COLUMNS_PER_TICK_LIMIT);
			while (next < target) {
				BlockPos line = columns.get(next);
				Map<BlockPos, BlockState> cut = column(line);
				if (cut == null) {
					skipped++;
					GAPS.add(new Gap(level, line, level.getGameTime() + 1200));
				} else {
					if (!ObeliskCorruption.reserveBudget(level, cut.size())) return false;
					for (var entry : cut.entrySet()) {
						level.setBlock(entry.getKey(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
						level.levelEvent(2001, entry.getKey(), Block.getId(entry.getValue()));
					}
					motes(level, line, 4);
				}
				next++;
			}
			if (next < columns.size()) return false;
			if (skipped > 0) {
				tell("gaps", skipped).send(player);
				Cues.play(player, Cues.Cue.INTERRUPT);
			}
			return true;
		}

		private Map<BlockPos, BlockState> column(BlockPos line) {
			if (player.distanceToSqr(Vec3.atCenterOf(line)) > BlockBreaker.MAX_DISTANCE * BlockBreaker.MAX_DISTANCE
				|| !ObeliskCorruption.ticking(level, line)) return null;
			Columns.Surface surface = Columns.surface(level, line.getX(), line.getZ(), line.getY(), 4);
			if (!surface.found() || surface.y() < line.getY() - 3) return null;
			BlockPos top = line.atY(surface.y());
			if (Columns.peopleNear(level, player, new AABB(top.below()).expandTowards(0, 2, 0), 2)) return null;
			Map<BlockPos, BlockState> cut = new LinkedHashMap<>();
			for (BlockPos pos : List.of(top.above(), top, top.below())) {
				BlockState state = level.getBlockState(pos);
				if (state.isAir()) continue;
				if (Columns.protect(level, player, pos, state) != null) return null;
				if (pos.equals(top.above()) ? !Columns.cover(state)
					: !Columns.cover(state) && !state.is(VeldarTags.DIG_GROUND) && !state.is(VeldarTags.BLACKENS_TO_STONE)
						&& !ObeliskCorruption.blackened(state)) return null;
				if (!PlayerBlockBreakEvents.BEFORE.invoker().beforeBlockBreak(level, player, pos, state, null)) return null;
				cut.put(pos, state);
			}
			return cut;
		}
	}
}
