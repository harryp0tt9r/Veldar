package dev.veldar.command;

import java.util.Optional;

import org.jspecify.annotations.Nullable;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import dev.veldar.artifact.Grant;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.master.MasterDef;
import dev.veldar.master.MasterService;
import dev.veldar.master.Masters;
import dev.veldar.text.Texts;

/**
 * /veldar give <вещь> [ступень] [ник] [reissue] (§8.3): issues the master to an online player at the given stage (1 to 3,
 * default MasterRegistry.ISSUED_STAGE = 1 since 0.2.1) and hands it over (Delivery). An issued master is refused unless
 * reissue is written: then a new instance replaces it and the old one falls silent wherever it is. A target who already
 * owns another master is issued anyway and silently (0.2.14: the warning is gone). A dead target (on the death screen) is refused: its
 * inventory is gone on respawn, the new instance with it. The stage word is a number node ahead of the nickname node, so
 * a nickname made only of digits needs the stage written too; any number is read as a stage and refused with the range
 * when it is outside it.
 */
public final class GiveCommand {
	private static final String ADDITIONAL = "additional";

	private enum Issuance { PRIMARY, REISSUE, ADDITIONAL }

	private GiveCommand() {
	}

	// The master is read before the player (arguments run left to right), so a wrong word is answered before a nickname;
	// the stage node comes before the nickname node, which an all-digit word would also fit
	static LiteralArgumentBuilder<CommandSourceStack> node() {
		return Commands.literal(Texts.CMD_GIVE).then(Commands.argument(VeldarCommands.ARG_TARGET, TargetArgument.target())
			.executes(ctx -> give(ctx, master(ctx), MasterRegistry.ISSUED_STAGE, self(ctx), Issuance.PRIMARY))
			.then(Commands.literal(Texts.REISSUE).executes(ctx -> give(ctx, master(ctx), MasterRegistry.ISSUED_STAGE, self(ctx), Issuance.REISSUE)))
			.then(Commands.literal(ADDITIONAL).executes(ctx -> give(ctx, master(ctx), MasterRegistry.ISSUED_STAGE, self(ctx), Issuance.ADDITIONAL)))
			.then(Commands.argument(VeldarCommands.ARG_STAGE, IntegerArgumentType.integer())
				.executes(ctx -> give(ctx, master(ctx), stage(ctx), self(ctx), Issuance.PRIMARY))
				.then(Commands.literal(Texts.REISSUE).executes(ctx -> give(ctx, master(ctx), stage(ctx), self(ctx), Issuance.REISSUE)))
				.then(Commands.literal(ADDITIONAL).executes(ctx -> give(ctx, master(ctx), stage(ctx), self(ctx), Issuance.ADDITIONAL)))
				.then(nickname(true)))
			.then(nickname(false)));
	}

	// The nickname node and its reissue; the stage is the stage node's when the node follows it
	private static ArgumentBuilder<CommandSourceStack, ?> nickname(boolean afterStage) {
		return Commands.argument(VeldarCommands.ARG_PLAYER, EntityArgument.player())
			.executes(ctx -> give(ctx, master(ctx), afterStage ? stage(ctx) : MasterRegistry.ISSUED_STAGE, EntityArgument.getPlayer(ctx, VeldarCommands.ARG_PLAYER), Issuance.PRIMARY))
			.then(Commands.literal(Texts.REISSUE)
				.executes(ctx -> give(ctx, master(ctx), afterStage ? stage(ctx) : MasterRegistry.ISSUED_STAGE, EntityArgument.getPlayer(ctx, VeldarCommands.ARG_PLAYER), Issuance.REISSUE)))
			.then(Commands.literal(ADDITIONAL)
				.executes(ctx -> give(ctx, master(ctx), afterStage ? stage(ctx) : MasterRegistry.ISSUED_STAGE, EntityArgument.getPlayer(ctx, VeldarCommands.ARG_PLAYER), Issuance.ADDITIONAL)));
	}

	public static Component syntax(boolean nick) {
		return Texts.cmd(Texts.CMD_GIVE, CommandTexts.master(), CommandTexts.stageOptional(),
			nick ? CommandTexts.player() : CommandTexts.playerOptional(), CommandTexts.optional(Texts.REISSUE + "|" + ADDITIONAL));
	}

	private static ServerPlayer self(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		return VeldarCommands.self(ctx.getSource(), syntax(true));
	}

	private static MasterDef master(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		if (!(TargetArgument.get(ctx, VeldarCommands.ARG_TARGET) instanceof ArtifactTarget.Master(MasterDef def))) {
			throw VeldarCommands.failure(CommandTexts.GIVE_HAND);
		}
		return def;
	}

	// The stage word, 1 to the master's maximum; anything else is answered with the range
	private static int stage(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		int stage = IntegerArgumentType.getInteger(ctx, VeldarCommands.ARG_STAGE);
		if (stage < MasterRegistry.ISSUED_STAGE || stage > Masters.MAX_STAGE) {
			throw VeldarCommands.failure(CommandTexts.GIVE_STAGE_RANGE, MasterRegistry.ISSUED_STAGE, Masters.MAX_STAGE);
		}
		return stage;
	}

	private static int give(CommandContext<CommandSourceStack> ctx, MasterDef def, int stage, ServerPlayer target, Issuance mode)
			throws CommandSyntaxException {
		// EntityArgument finds a player on the death screen too; the registry is not touched for one
		if (!target.isAlive()) throw VeldarCommands.failure(CommandTexts.GIVE_DEAD, target.getPlainTextName());
		CommandSourceStack source = ctx.getSource();
		MinecraftServer server = source.getServer();
		MasterRegistry registry = MasterRegistry.get(server);
		MasterEntry before = registry.entry(def.id());
		if (before != null && mode == Issuance.PRIMARY) throw issuedAlready(def, before.owner().orElse(null), target);
		Optional<MasterService.Issued> issued = switch (mode) {
			case PRIMARY -> MasterService.issue(server, def, target.nameAndId(), stage);
			case REISSUE -> Optional.of(MasterService.reissue(server, def, target.nameAndId(), stage));
			case ADDITIONAL -> Optional.of(MasterService.issueAdditional(server, def, target.nameAndId(), stage));
		};
		if (issued.isEmpty()) throw issuedAlready(def, null, target);
		Delivery.giveOrDrop(target, issued.get().stack());
		// «Полоз: владелец - Аня, ступень 2.»
		VeldarCommands.report(source, Component.translatable(CommandTexts.GIVE_DONE,
			Texts.master(def.id()), target.getPlainTextName(), issued.get().entry().stage()));
		return 1;
	}

	// Give always leaves the choice of adding a copy or replacing the primary to the administrator.
	private static CommandSyntaxException issuedAlready(MasterDef def, @Nullable Grant owner, ServerPlayer target) {
		String name = target.getPlainTextName();
		Component additional = Texts.cmd(Texts.CMD_GIVE, def.path(), name, ADDITIONAL);
		Component replace = Texts.cmd(Texts.CMD_GIVE, def.path(), name, Texts.REISSUE);
		return owner == null
			? VeldarCommands.failure(CommandTexts.GIVE_ISSUED_UNOWNED, Texts.master(def.id()), additional, replace)
			: VeldarCommands.failure(CommandTexts.GIVE_ISSUED, Texts.master(def.id()), Texts.player(owner), additional, replace);
	}
}
