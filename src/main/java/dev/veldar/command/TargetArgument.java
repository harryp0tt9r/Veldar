package dev.veldar.command;

import java.util.Collection;
import java.util.concurrent.CompletableFuture;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;

import dev.veldar.text.Texts;

/**
 * veldar:target: one master of the table (id, legacy id, Skript alias, Russian name) or hand. Registered with
 * ArgumentTypeRegistry, so the client parses, colours and suggests it itself; it has no state, which is why all needs
 * a class of its own (TargetOrAllArgument): the client rebuilds an argument from its class alone.
 */
public final class TargetArgument implements ArgumentType<ParsedTarget> {
	public static TargetArgument target() {
		return new TargetArgument();
	}

	// The target the command names; a word that names none is refused here, when the command runs (ParsedTarget)
	public static ArtifactTarget get(CommandContext<?> context, String name) throws CommandSyntaxException {
		return switch (context.getArgument(name, ParsedTarget.class)) {
			case ArtifactTarget target -> target;
			case ParsedTarget.Unknown unknown -> throw MasterAliases.unknown(unknown);
		};
	}

	@Override
	public ParsedTarget parse(StringReader reader) throws CommandSyntaxException {
		return MasterAliases.parse(reader, false);
	}

	// give takes a master by name only (§8.3), so hand is not offered under it; the context is the same on the client
	@Override
	public <S> CompletableFuture<Suggestions> listSuggestions(CommandContext<S> context, SuggestionsBuilder builder) {
		boolean give = context.getLastChild().getNodes().stream()
			.anyMatch(parsed -> parsed.getNode() instanceof LiteralCommandNode<S> literal && literal.getLiteral().equals(Texts.CMD_GIVE));
		return MasterAliases.suggest(builder, !give, false);
	}

	@Override
	public Collection<String> getExamples() {
		return MasterAliases.examples();
	}
}
