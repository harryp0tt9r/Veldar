package dev.veldar.command;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;

import dev.veldar.text.Texts;

// veldar:target_or_all: a target as TargetArgument takes it, or all («все»): every issued master (allow and deny only)
public final class TargetOrAllArgument implements ArgumentType<ParsedTarget> {
	public static TargetOrAllArgument targetOrAll() {
		return new TargetOrAllArgument();
	}

	@Override
	public ParsedTarget parse(StringReader reader) throws CommandSyntaxException {
		return MasterAliases.parse(reader, true);
	}

	@Override
	public <S> CompletableFuture<Suggestions> listSuggestions(CommandContext<S> context, SuggestionsBuilder builder) {
		return MasterAliases.suggest(builder, true, true);
	}

	@Override
	public Collection<String> getExamples() {
		List<String> examples = new ArrayList<>(MasterAliases.examples());
		examples.add(Texts.TARGET_ALL);
		return examples;
	}
}
