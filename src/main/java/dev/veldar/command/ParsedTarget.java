package dev.veldar.command;

/**
 * What a target argument read: a target, or a word that names none. An unknown word (the Hearth's keys too) is answered
 * when the command runs (TargetArgument.get), not while it is typed: the explanation lists every id, far wider than the
 * one line the client shows a parse error in, and a half-typed «все» or «рука» would flash it.
 */
public sealed interface ParsedTarget permits ArtifactTarget, ParsedTarget.Unknown {
	record Unknown(String raw, boolean allowAll) implements ParsedTarget {
	}
}
