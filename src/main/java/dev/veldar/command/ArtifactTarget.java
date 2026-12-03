package dev.veldar.command;

import dev.veldar.master.MasterDef;

/**
 * What a target argument names: a master of the table by id, alias or Russian name; the sender's main hand (hand,
 * «рука»); or every issued master (all, «все», only for allow and deny).
 */
public sealed interface ArtifactTarget extends ParsedTarget permits ArtifactTarget.Master, ArtifactTarget.Held, ArtifactTarget.All {
	Held HELD = new Held();
	All ALL = new All();

	record Master(MasterDef def) implements ArtifactTarget {
	}

	record Held() implements ArtifactTarget {
	}

	record All() implements ArtifactTarget {
	}
}
