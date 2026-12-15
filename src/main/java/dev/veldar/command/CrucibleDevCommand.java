package dev.veldar.command;

import java.util.Optional;

import org.jspecify.annotations.Nullable;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import dev.veldar.VeldarPermissions;
import dev.veldar.crucible.CrucibleBlockEntity;
import dev.veldar.rite.crucible.CrucibleRiteService;

public final class CrucibleDevCommand {
	private CrucibleDevCommand() {
	}

	public static LiteralArgumentBuilder<CommandSourceStack> node() {
		return Commands.literal("veldar-dev")
			.requires(CrucibleDevCommand::allowed)
			.then(Commands.literal("crucible")
				.then(Commands.literal("state").executes(CrucibleDevCommand::state))
				.then(Commands.literal("abort").executes(CrucibleDevCommand::abort))
				.then(Commands.literal("seed").executes(CrucibleDevCommand::seed)));
	}

	private static boolean allowed(CommandSourceStack source) {
		ServerPlayer player = source.getPlayer();
		return VeldarPermissions.isAdmin(source) || player != null && source.getServer().isSingleplayerOwner(player.nameAndId());
	}

	private static int state(CommandContext<CommandSourceStack> context) {
		Target target = target(context);
		if (target == null) return 0;
		Optional<CrucibleRiteService.DebugState> found = CrucibleRiteService.state(target.level, target.pos);
		if (found.isEmpty()) return fail(context, "На Горниле нет активного обряда.");
		CrucibleRiteService.DebugState state = found.orElseThrow();
		String claims = state.claims().stream().map(CrucibleDevCommand::claim).toList().toString();
		return ok(context, "Обряд " + state.nonce() + ": фаза " + state.phase() + ", тик " + state.elapsed()
			+ ", claims " + claims + ", отмена " + state.abortFlag().orElse("нет") + ".");
	}

	private static int abort(CommandContext<CommandSourceStack> context) {
		Target target = target(context);
		if (target == null) return 0;
		if (!CrucibleRiteService.abort(target.level, target.pos)) return fail(context, "На Горниле нет активного обряда.");
		return ok(context, "Обряд бесплатно остановлен.");
	}

	private static int seed(CommandContext<CommandSourceStack> context) {
		Target target = target(context);
		if (target == null) return 0;
		if (CrucibleRiteService.state(target.level, target.pos).isEmpty()) return fail(context, "На Горниле нет активного обряда.");
		return ok(context, "Событийный seed: " + CrucibleRiteService.seed(target.level, target.pos) + ".");
	}

	private static @Nullable Target target(CommandContext<CommandSourceStack> context) {
		ServerPlayer player = context.getSource().getPlayer();
		if (player == null) {
			fail(context, "Команда только для игрока.");
			return null;
		}
		HitResult hit = player.pick(8.0, 0.0F, false);
		if (!(hit instanceof BlockHitResult blockHit) || hit.getType() != HitResult.Type.BLOCK) {
			fail(context, "Посмотрите на Горнило.");
			return null;
		}
		ServerLevel level = context.getSource().getLevel();
		BlockPos pos = blockHit.getBlockPos();
		BlockEntity entity = level.getBlockEntity(pos);
		if (!(entity instanceof CrucibleBlockEntity)) {
			fail(context, "Посмотрите на Горнило.");
			return null;
		}
		return new Target(level, pos);
	}

	private static String claim(GlobalPos pos) {
		return pos.dimension().identifier() + " " + pos.pos().getX() + " " + pos.pos().getY() + " " + pos.pos().getZ();
	}

	private static int ok(CommandContext<CommandSourceStack> context, String text) {
		context.getSource().sendSuccess(() -> Component.literal(text), false);
		return 1;
	}

	private static int fail(CommandContext<CommandSourceStack> context, String text) {
		context.getSource().sendFailure(Component.literal(text));
		return 0;
	}

	private record Target(ServerLevel level, BlockPos pos) {
	}
}
