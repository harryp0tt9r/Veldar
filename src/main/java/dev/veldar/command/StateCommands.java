package dev.veldar.command;

import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.ArtifactMemory;
import dev.veldar.artifact.Artifacts;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.item.VeldarComponents;
import dev.veldar.master.MasterDef;
import dev.veldar.master.MasterService;
import dev.veldar.master.MasterService.PromoteSource;
import dev.veldar.master.MasterService.Promotion;
import dev.veldar.memory.MemoryDef;
import dev.veldar.memory.MemoryRules;
import dev.veldar.memory.MemoryService;
import dev.veldar.power.LoadoutService;
import dev.veldar.text.Texts;

/**
 * stage, memory and cooldown-reset (§8.3): the admin's test levers. stage sets a master's stage in the registry (0 to
 * its maximum) or a held player artifact's own; memory sets a counter of the held artifact (never below 0, D22);
 * cooldown-reset ends every cooldown of an online player. Every write to a held stack makes the holder's loadout stale.
 */
public final class StateCommands {
	// The memory counters of the held artifact: its definition's primary counter first, then those it carries
	private static final SuggestionProvider<CommandSourceStack> COUNTERS = (context, builder) -> {
		ServerPlayer player = context.getSource().getPlayer();
		Set<String> counters = new LinkedHashSet<>();
		if (player != null) {
			ItemStack stack = player.getMainHandItem();
			MemoryRules.def(stack).ifPresent(def -> counters.add(def.counter()));
			counters.addAll(Artifacts.memory(stack).counters().keySet());
		}
		return SharedSuggestionProvider.suggest(counters, builder);
	};

	private StateCommands() {
	}

	static LiteralArgumentBuilder<CommandSourceStack> stage() {
		return Commands.literal(Texts.CMD_STAGE).then(Commands.argument(VeldarCommands.ARG_TARGET, TargetArgument.target())
			.then(Commands.argument(VeldarCommands.ARG_STAGE, IntegerArgumentType.integer(0, ArtifactData.MAX_STAGE)).executes(StateCommands::stage)));
	}

	static LiteralArgumentBuilder<CommandSourceStack> memory() {
		return Commands.literal(Texts.CMD_MEMORY).then(Commands.argument(VeldarCommands.ARG_VALUE, IntegerArgumentType.integer(0))
			.executes(ctx -> memory(ctx, Optional.empty()))
			.then(Commands.argument(VeldarCommands.ARG_COUNTER, StringArgumentType.word()).suggests(COUNTERS)
				.executes(ctx -> memory(ctx, Optional.of(StringArgumentType.getString(ctx, VeldarCommands.ARG_COUNTER))))));
	}

	static LiteralArgumentBuilder<CommandSourceStack> cooldownReset() {
		return Commands.literal(Texts.CMD_COOLDOWN_RESET)
			.executes(ctx -> cooldownReset(ctx, VeldarCommands.self(ctx.getSource(), Texts.cmd(Texts.CMD_COOLDOWN_RESET, CommandTexts.player()))))
			.then(Commands.argument(VeldarCommands.ARG_PLAYER, EntityArgument.player())
				.executes(ctx -> cooldownReset(ctx, EntityArgument.getPlayer(ctx, VeldarCommands.ARG_PLAYER))));
	}

	private static int stage(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		CommandSourceStack source = ctx.getSource();
		int stage = IntegerArgumentType.getInteger(ctx, VeldarCommands.ARG_STAGE);
		switch (TargetArgument.get(ctx, VeldarCommands.ARG_TARGET)) {
			case ArtifactTarget.Master(MasterDef def) -> stageOf(source, def, null, stage);
			case ArtifactTarget.Held _ -> {
				HeldItem hand = HeldItem.of(VeldarCommands.player(source));
				switch (hand.kind()) {
					case ISSUED -> stageOf(source, hand.def(), hand.entry().instance(), stage);
					case PLAYER_ARTIFACT -> {
						ArtifactData data = hand.data();
						if (data.stage() == stage) throw VeldarCommands.failure(CommandTexts.STAGE_SAME, hand.label(), CommandTexts.stageValue(stage));
						hand.stack().set(VeldarComponents.ARTIFACT, data.withStage(stage));
						LoadoutService.markDirty(hand.holder());
						Veldar.LOGGER.info("[Veldar] артефакт {} у {}: ступень {}", data.instance(), hand.holder().getPlainTextName(), stage);
						VeldarCommands.report(source, Component.translatable(CommandTexts.STAGE_DONE, hand.label(), CommandTexts.stageValue(stage)));
					}
					default -> throw hand.refusal();
				}
			}
			case ArtifactTarget.All _ -> throw VeldarCommands.failure(CommandTexts.ONE_TARGET, Texts.TARGET_ALL);
		}
		return 1;
	}

	private static void stageOf(CommandSourceStack source, MasterDef def, @Nullable UUID instance, int stage) throws CommandSyntaxException {
		UUID target = AccessCommands.target(source.getServer(), def, instance).instance();
		switch (MasterService.promote(source.getServer(), def.id(), target, new Promotion.Stage(stage), PromoteSource.ADMIN, false).status()) {
			case CHANGED -> VeldarCommands.report(source,
				Component.translatable(CommandTexts.STAGE_DONE, Texts.master(def.id()), CommandTexts.stageValue(stage)));
			case UNCHANGED -> throw VeldarCommands.failure(CommandTexts.STAGE_SAME, Texts.master(def.id()), CommandTexts.stageValue(stage));
			case OUT_OF_RANGE -> throw VeldarCommands.failure(CommandTexts.STAGE_RANGE, def.maxStage());
			default -> throw AccessCommands.notIssued(def);
		}
	}

	/**
	 * Sets a counter of the main-hand artifact through MemoryService.set: the primary counter of its definition unless
	 * one is named. The counter feeds the cooldown length (tier 2), so the loadout is made stale here: set leaves it to
	 * the caller.
	 */
	private static int memory(CommandContext<CommandSourceStack> ctx, Optional<String> named) throws CommandSyntaxException {
		ServerPlayer player = VeldarCommands.player(ctx.getSource());
		ItemStack stack = player.getMainHandItem();
		Optional<MemoryDef> def = MemoryRules.def(stack);
		if (!Artifacts.isArtifact(stack) || def.isEmpty()) throw VeldarCommands.failure(CommandTexts.MEMORY_NO_ARTIFACT);
		String counter = named.orElse(def.get().counter());
		if (!ArtifactMemory.isValidKey(counter)) throw VeldarCommands.failure(CommandTexts.MEMORY_BAD_COUNTER, counter);
		int value = IntegerArgumentType.getInteger(ctx, VeldarCommands.ARG_VALUE);
		int tier = MemoryService.set(stack, counter, value);
		if (Artifacts.memory(stack).get(counter) != value) throw VeldarCommands.failure(CommandTexts.MEMORY_FULL, counter);
		LoadoutService.markDirty(player);
		Veldar.LOGGER.info("[Veldar] память {} у {}: {} = {}", Artifacts.label(stack).getString(), player.getPlainTextName(), counter, value);
		// «Полоз: память 120, уровень 1.», «Полоз: счётчик памяти kills - 7.»
		Component label = Artifacts.label(stack);
		VeldarCommands.reply(ctx.getSource(), counter.equals(def.get().counter())
			? Component.translatable(CommandTexts.MEMORY_DONE, label, value, tier)
			: Component.translatable(CommandTexts.MEMORY_COUNTER, label, counter, value));
		return 1;
	}

	private static int cooldownReset(CommandContext<CommandSourceStack> ctx, ServerPlayer target) {
		CooldownService.resetAll(target);
		VeldarCommands.report(ctx.getSource(), Component.translatable(CommandTexts.COOLDOWN_RESET_DONE, target.getPlainTextName()));
		return 1;
	}
}
