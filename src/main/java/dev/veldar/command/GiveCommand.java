package dev.veldar.command;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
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
 * /veldar give <вещь> [ник] [reissue] (§8.3): issues the master at stage 2 to an online player and hands it over
 * (Delivery). An issued master is refused unless reissue is written: then a new instance replaces it and the old one
 * falls silent wherever it is. A target who already owns another master is issued anyway, the sender is warned (A46).
 * A dead target (on the death screen) is refused: its inventory is gone on respawn, the new instance with it.
 */
public final class GiveCommand {
	private GiveCommand() {
	}

	// The master is read before the player (arguments run left to right), so a wrong word is answered before a nickname
	static LiteralArgumentBuilder<CommandSourceStack> node() {
		return Commands.literal(Texts.CMD_GIVE).then(Commands.argument(VeldarCommands.ARG_TARGET, TargetArgument.target())
			.executes(ctx -> give(ctx, master(ctx), self(ctx), false))
			.then(Commands.literal(Texts.REISSUE).executes(ctx -> give(ctx, master(ctx), self(ctx), true)))
			.then(Commands.argument(VeldarCommands.ARG_PLAYER, EntityArgument.player())
				.executes(ctx -> give(ctx, master(ctx), EntityArgument.getPlayer(ctx, VeldarCommands.ARG_PLAYER), false))
				.then(Commands.literal(Texts.REISSUE)
					.executes(ctx -> give(ctx, master(ctx), EntityArgument.getPlayer(ctx, VeldarCommands.ARG_PLAYER), true)))));
	}

	public static Component syntax(boolean nick) {
		return Texts.cmd(Texts.CMD_GIVE, CommandTexts.master(), nick ? CommandTexts.player() : CommandTexts.playerOptional(),
			CommandTexts.optional(Texts.REISSUE));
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

	private static int give(CommandContext<CommandSourceStack> ctx, MasterDef def, ServerPlayer target, boolean reissue)
			throws CommandSyntaxException {
		// EntityArgument finds a player on the death screen too; the registry is not touched for one
		if (!target.isAlive()) throw VeldarCommands.failure(CommandTexts.GIVE_DEAD, target.getPlainTextName());
		CommandSourceStack source = ctx.getSource();
		MinecraftServer server = source.getServer();
		MasterRegistry registry = MasterRegistry.get(server);
		MasterEntry before = registry.entry(def.id());
		if (before != null && !reissue) throw issuedAlready(def, before.owner().orElse(null), target);
		// Other masters the target owns already: one per player is the shrines' rule (0.4); here only a warning
		List<Component> owned = new ArrayList<>();
		for (Identifier id : registry.ownedBy(target.getUUID())) {
			if (!id.equals(def.id()) && Masters.byId(id).isPresent()) owned.add(Texts.master(id));
		}
		Optional<MasterService.Issued> issued = before == null
			? MasterService.issue(server, def, target.nameAndId())
			: Optional.of(MasterService.reissue(server, def, target.nameAndId()));
		if (issued.isEmpty()) throw issuedAlready(def, null, target);
		Delivery.giveOrDrop(target, issued.get().stack());
		// «Полоз: владелец - Аня, ступень 2.»
		VeldarCommands.report(source, Component.translatable(before == null ? CommandTexts.GIVE_DONE : CommandTexts.GIVE_REISSUED,
			Texts.master(def.id()), target.getPlainTextName(), issued.get().entry().stage()));
		if (!owned.isEmpty()) VeldarCommands.reply(source, Component.translatable(CommandTexts.GIVE_OWNS, target.getPlainTextName(),
			VeldarCommands.joined(owned)));
		return 1;
	}

	// «Полоз: уже есть владелец - Аня. Выдать новую: /veldar give great_serpent Аня reissue»; an issued master can have no
	// owner left (deny takes the ownership too)
	private static CommandSyntaxException issuedAlready(MasterDef def, @Nullable Grant owner, ServerPlayer target) {
		Component again = Texts.cmd(Texts.CMD_GIVE, def.path(), target.getPlainTextName(), Texts.REISSUE);
		return owner == null
			? VeldarCommands.failure(CommandTexts.GIVE_ISSUED_UNOWNED, Texts.master(def.id()), again)
			: VeldarCommands.failure(CommandTexts.GIVE_ISSUED, Texts.master(def.id()), Texts.player(owner), again);
	}
}
