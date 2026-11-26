package dev.veldar.command;

import java.util.ArrayList;
import java.util.List;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import dev.veldar.master.MasterDef;
import dev.veldar.master.MasterService;
import dev.veldar.master.MasterService.PromoteResult;
import dev.veldar.master.MasterService.PromoteSource;
import dev.veldar.master.MasterService.PromoteStatus;
import dev.veldar.master.MasterService.Promotion;
import dev.veldar.text.Texts;
import dev.veldar.upgrade.Upgrades;

public final class TuneCommand {
	private static final SuggestionProvider<CommandSourceStack> TUNING = (context, builder) -> {
		List<String> suggestions = new ArrayList<>();
		suggestions.add(Texts.TARGET_ALL);
		if (TargetArgument.get(context, VeldarCommands.ARG_TARGET) instanceof ArtifactTarget.Master(MasterDef def)) {
			Upgrades.availableTuning(def.id()).stream().map(Identifier::toString).forEach(suggestions::add);
		}
		return SharedSuggestionProvider.suggest(suggestions, builder);
	};

	private TuneCommand() {
	}

	static LiteralArgumentBuilder<CommandSourceStack> node() {
		return Commands.literal(Texts.CMD_TUNE).then(Commands.argument(VeldarCommands.ARG_TARGET, TargetArgument.target())
			.then(Commands.literal(Texts.TARGET_ALL)
				.executes(context -> tune(context, true, false))
				.then(Commands.literal(Texts.FORCE).executes(context -> tune(context, true, true))))
			.then(Commands.argument(VeldarCommands.ARG_TUNING, StringArgumentType.word()).suggests(TUNING)
				.executes(context -> tune(context, false, false))
				.then(Commands.literal(Texts.FORCE).executes(context -> tune(context, false, true)))));
	}

	private static int tune(CommandContext<CommandSourceStack> context, boolean all, boolean force) throws CommandSyntaxException {
		CommandSourceStack source = context.getSource();
		if (!(TargetArgument.get(context, VeldarCommands.ARG_TARGET) instanceof ArtifactTarget.Master(MasterDef def))) {
			throw VeldarCommands.failure(CommandTexts.TUNE_MASTER_ONLY);
		}
		Promotion promotion = all ? new Promotion.All() : new Promotion.Tuning(tuning(context, def));
		PromoteResult result = MasterService.promote(source.getServer(), def.id(), promotion, PromoteSource.ADMIN, force);
		Identifier tuning = all ? null : ((Promotion.Tuning) promotion).tuning();
		switch (result.status()) {
			case CHANGED -> {
				Component message = all ? Component.translatable(CommandTexts.TUNE_ALL_DONE, Texts.master(def.id()))
					: Component.translatable(CommandTexts.TUNE_DONE, Texts.master(def.id()), tuning.toString());
				VeldarCommands.report(source, message);
			}
			case UNCHANGED -> throw VeldarCommands.failure(all ? CommandTexts.TUNE_ALL_SAME : CommandTexts.TUNE_SAME,
				Texts.master(def.id()), all ? Texts.TARGET_ALL : tuning.toString());
			case PARTIAL -> throw VeldarCommands.failure(CommandTexts.TUNE_ALL_PARTIAL, Texts.master(def.id()));
			case NO_ENTRY, UNKNOWN_MASTER -> throw AccessCommands.notIssued(def);
			case UNKNOWN_TUNING -> throw VeldarCommands.failure(CommandTexts.TUNE_UNKNOWN, Texts.master(def.id()), tuning.toString());
			case UNAVAILABLE -> throw VeldarCommands.failure(CommandTexts.TUNE_UNAVAILABLE, Texts.master(def.id()), tuning.toString());
			case OUT_OF_RANGE -> throw VeldarCommands.failure(CommandTexts.STAGE_RANGE, def.maxStage());
		}
		return 1;
	}

	private static Identifier tuning(CommandContext<CommandSourceStack> context, MasterDef def) throws CommandSyntaxException {
		String value = StringArgumentType.getString(context, VeldarCommands.ARG_TUNING);
		Identifier tuning = Identifier.tryParse(value);
		if (tuning == null) throw VeldarCommands.failure(CommandTexts.TUNE_UNKNOWN, Texts.master(def.id()), value);
		return tuning;
	}
}
