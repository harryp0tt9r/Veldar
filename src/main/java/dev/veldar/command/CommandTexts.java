package dev.veldar.command;

import java.util.List;

import net.minecraft.network.chat.Component;

import dev.veldar.master.Masters;
import dev.veldar.text.Texts;

/**
 * Lang keys of the commands (veldar.cmd.*) and of the help (veldar.help.*), and the placeholders a command line shows
 * for its arguments («<вещь>», «[ник]»). Command words come from Texts, so the lines follow the tree.
 */
public final class CommandTexts {
	// Shared refusals and argument errors
	public static final String CONSOLE_NICK = "veldar.cmd.console_nick";
	public static final String PLAYER_ONLY = "veldar.cmd.player_only";
	public static final String ONE_PLAYER = "veldar.cmd.one_player";
	public static final String UNKNOWN_MASTER = "veldar.cmd.unknown_master";
	public static final String ONE_TARGET = "veldar.cmd.one_target";
	public static final String HEARTH = "veldar.cmd.hearth";
	public static final String NOT_ISSUED = "veldar.cmd.not_issued";
	public static final String NOBODY = "veldar.cmd.nobody";
	public static final String NONE = "veldar.cmd.none";
	// A master or a player artifact inside a sentence, in the case it needs («вещи мастера» is genitive and dative alike),
	// and a stage with its name
	public static final String CASE_MASTER = "veldar.cmd.case.master";
	public static final String CASE_MASTERS_DATIVE = "veldar.cmd.case.masters_dative";
	public static final String CASE_ARTIFACT_GENITIVE = "veldar.cmd.case.artifact_genitive";
	public static final String CASE_ARTIFACT_DATIVE = "veldar.cmd.case.artifact_dative";
	public static final String STAGE_NAMED = "veldar.cmd.stage_named";
	public static final String SUGGEST_HAND = "veldar.cmd.suggest.hand";
	public static final String SUGGEST_ALL = "veldar.cmd.suggest.all";

	// What the main hand holds, when the command needs something else there
	public static final String HAND_EMPTY = "veldar.cmd.hand.empty";
	public static final String HAND_PLAIN = "veldar.cmd.hand.plain";
	public static final String HAND_TWIN = "veldar.cmd.hand.twin";
	public static final String HAND_UNKNOWN = "veldar.cmd.hand.unknown";
	public static final String HAND_UNISSUED = "veldar.cmd.hand.unissued";
	public static final String HAND_BLANK_ISSUED = "veldar.cmd.hand.blank_issued";

	public static final String GIVE_DONE = "veldar.cmd.give.done";
	public static final String GIVE_REISSUED = "veldar.cmd.give.reissued";
	public static final String GIVE_ISSUED = "veldar.cmd.give.issued";
	public static final String GIVE_OWNS = "veldar.cmd.give.owns";
	public static final String GIVE_HAND = "veldar.cmd.give.hand";
	public static final String GIVE_FULL = "veldar.cmd.give.full";
	public static final String GIVE_DEAD = "veldar.cmd.give.dead";

	public static final String FRAME_DONE = "veldar.cmd.frame.done";
	public static final String FRAME_NOT_FRAMEABLE = "veldar.cmd.frame.not_frameable";
	public static final String FRAME_ALREADY = "veldar.cmd.frame.already";
	public static final String FRAME_EMPTY_OTHER = "veldar.cmd.frame.empty_other";

	public static final String OWNER_DONE = "veldar.cmd.owner.done";
	public static final String OWNER_ADOPTED = "veldar.cmd.owner.adopted";
	public static final String OWNER_SAME = "veldar.cmd.owner.same";
	public static final String ALLOW_DONE = "veldar.cmd.allow.done";
	public static final String ALLOW_SAME = "veldar.cmd.allow.same";
	public static final String ALLOW_FULL = "veldar.cmd.allow.full";
	public static final String NONE_ISSUED = "veldar.cmd.none_issued";
	public static final String DENY_DONE = "veldar.cmd.deny.done";
	public static final String DENY_SAME = "veldar.cmd.deny.same";
	public static final String ACCESS_LIST = "veldar.cmd.access.list";
	public static final String ACCESS_NONE = "veldar.cmd.access.none";
	public static final String ACCESS_OWNER = "veldar.cmd.access.owner";

	public static final String STAGE_DONE = "veldar.cmd.stage.done";
	public static final String STAGE_RANGE = "veldar.cmd.stage.range";
	public static final String STAGE_SAME = "veldar.cmd.stage.same";
	public static final String MEMORY_DONE = "veldar.cmd.memory.done";
	public static final String MEMORY_COUNTER = "veldar.cmd.memory.counter";
	public static final String MEMORY_NO_ARTIFACT = "veldar.cmd.memory.no_artifact";
	public static final String MEMORY_BAD_COUNTER = "veldar.cmd.memory.bad_counter";
	public static final String MEMORY_FULL = "veldar.cmd.memory.full";
	public static final String COOLDOWN_RESET_DONE = "veldar.cmd.cooldown_reset.done";

	public static final String INFO_HEADER = "veldar.cmd.info.header";
	public static final String INFO_KIND = "veldar.cmd.info.kind";
	public static final String INFO_IDS = "veldar.cmd.info.ids";
	public static final String INFO_ID = "veldar.cmd.info.id";
	public static final String INFO_STAGE = "veldar.cmd.info.stage";
	public static final String INFO_SOCKETS = "veldar.cmd.info.sockets";
	public static final String INFO_OWNER = "veldar.cmd.info.owner";
	public static final String INFO_ALLOWED = "veldar.cmd.info.allowed";
	public static final String INFO_MEMORY = "veldar.cmd.info.memory";
	public static final String INFO_NOTCHES = "veldar.cmd.info.notches";
	public static final String INFO_SEASON = "veldar.cmd.info.season";
	public static final String INFO_INSTANCE = "veldar.cmd.info.instance";
	public static final String INFO_HOLDER = "veldar.cmd.info.holder";
	public static final String LIST_HEADER = "veldar.cmd.list.header";
	public static final String LIST_ISSUED = "veldar.cmd.list.issued";
	public static final String LIST_ISSUED_HOLDER = "veldar.cmd.list.issued_holder";
	public static final String LIST_UNISSUED = "veldar.cmd.list.unissued";
	public static final String LIST_UNKNOWN = "veldar.cmd.list.unknown";

	// The kinds /veldar info tells apart (HeldItem.Kind and an id of the table)
	public static final String KIND_MASTER = "veldar.cmd.info.kind.master";
	public static final String KIND_ARTIFACT = "veldar.cmd.info.kind.artifact";
	public static final String KIND_TWIN = "veldar.cmd.info.kind.twin";
	public static final String KIND_BLANK = "veldar.cmd.info.kind.blank";
	public static final String KIND_UNISSUED = "veldar.cmd.info.kind.unissued";
	public static final String KIND_UNKNOWN = "veldar.cmd.info.kind.unknown";

	// Help: the part every player sees, then the admin lines
	public static final String HELP_HEADER = "veldar.help.header";
	public static final String HELP_KEY_X = "veldar.help.key_x";
	public static final String HELP_KEY_Z = "veldar.help.key_z";
	public static final String HELP_TOOLTIP = "veldar.help.tooltip";
	public static final String HELP_HELP = "veldar.help.help";
	public static final String HELP_ADMIN = "veldar.help.admin";
	public static final String HELP_GIVE = "veldar.help.give";
	public static final String HELP_FRAME = "veldar.help.frame";
	public static final String HELP_OWNER = "veldar.help.owner";
	public static final String HELP_ALLOW = "veldar.help.allow";
	public static final String HELP_DENY = "veldar.help.deny";
	public static final String HELP_STAGE = "veldar.help.stage";
	public static final String HELP_ACCESS = "veldar.help.access";
	public static final String HELP_INFO = "veldar.help.info";
	public static final String HELP_MEMORY = "veldar.help.memory";
	public static final String HELP_COOLDOWN_RESET = "veldar.help.cooldown_reset";

	// Placeholders of command lines
	public static final String ARG_MASTER = "veldar.help.arg.master";
	public static final String ARG_TARGET_OR_ALL = "veldar.help.arg.target_or_all";
	public static final String ARG_TARGET_OPT = "veldar.help.arg.target_opt";
	public static final String ARG_PLAYER = "veldar.help.arg.player";
	public static final String ARG_PLAYER_OPT = "veldar.help.arg.player_opt";
	public static final String ARG_STAGE = "veldar.help.arg.stage";
	public static final String ARG_NUMBER = "veldar.help.arg.number";
	public static final String ARG_COUNTER_OPT = "veldar.help.arg.counter_opt";
	public static final String ARG_OPTIONAL = "veldar.help.arg.optional";

	// Every key above, for the lang test
	public static final List<String> KEYS = List.of(CONSOLE_NICK, PLAYER_ONLY, ONE_PLAYER, UNKNOWN_MASTER, ONE_TARGET, HEARTH, NOT_ISSUED,
		NOBODY, NONE, CASE_MASTER, CASE_MASTERS_DATIVE, CASE_ARTIFACT_GENITIVE, CASE_ARTIFACT_DATIVE, STAGE_NAMED, SUGGEST_HAND,
		SUGGEST_ALL, HAND_EMPTY, HAND_PLAIN, HAND_TWIN, HAND_UNKNOWN, HAND_UNISSUED, HAND_BLANK_ISSUED, GIVE_DONE, GIVE_REISSUED,
		GIVE_ISSUED, GIVE_OWNS, GIVE_HAND, GIVE_FULL, GIVE_DEAD, FRAME_DONE, FRAME_NOT_FRAMEABLE, FRAME_ALREADY, FRAME_EMPTY_OTHER,
		OWNER_DONE, OWNER_ADOPTED, OWNER_SAME, ALLOW_DONE, ALLOW_SAME, ALLOW_FULL, NONE_ISSUED, DENY_DONE, DENY_SAME, ACCESS_LIST,
		ACCESS_NONE, ACCESS_OWNER, STAGE_DONE, STAGE_RANGE, STAGE_SAME, MEMORY_DONE, MEMORY_COUNTER, MEMORY_NO_ARTIFACT, MEMORY_BAD_COUNTER,
		MEMORY_FULL, COOLDOWN_RESET_DONE, INFO_HEADER, INFO_KIND, INFO_IDS, INFO_ID, INFO_STAGE, INFO_SOCKETS, INFO_OWNER, INFO_ALLOWED,
		INFO_MEMORY, INFO_NOTCHES, INFO_SEASON, INFO_INSTANCE, INFO_HOLDER, LIST_HEADER, LIST_ISSUED, LIST_ISSUED_HOLDER, LIST_UNISSUED,
		LIST_UNKNOWN, KIND_MASTER, KIND_ARTIFACT, KIND_TWIN, KIND_BLANK, KIND_UNISSUED, KIND_UNKNOWN, HELP_HEADER, HELP_KEY_X, HELP_KEY_Z,
		HELP_TOOLTIP, HELP_HELP, HELP_ADMIN, HELP_GIVE, HELP_FRAME, HELP_OWNER, HELP_ALLOW, HELP_DENY, HELP_STAGE, HELP_ACCESS, HELP_INFO,
		HELP_MEMORY, HELP_COOLDOWN_RESET, ARG_MASTER, ARG_TARGET_OR_ALL, ARG_TARGET_OPT, ARG_PLAYER, ARG_PLAYER_OPT, ARG_STAGE, ARG_NUMBER,
		ARG_COUNTER_OPT, ARG_OPTIONAL);

	private CommandTexts() {
	}

	// «вещи мастера Полоз»: «Владелец вещи мастера Полоз», «допущен к вещи мастера Полоз»
	public static Component ofMaster(Component name) {
		return Component.translatable(CASE_MASTER, name);
	}

	// Masters after «к»: one is «вещи мастера Полоз», several «вещам мастеров Ночница, Полоз»
	public static Component toMasters(List<Component> names) {
		if (names.size() == 1) return ofMaster(names.getFirst());
		return Component.translatable(CASE_MASTERS_DATIVE, VeldarCommands.joined(names));
	}

	// A player artifact by its name: «Владелец артефакта Меч», «допущен к артефакту Меч»
	public static Component ofArtifact(Component label) {
		return Component.translatable(CASE_ARTIFACT_GENITIVE, label);
	}

	public static Component toArtifact(Component label) {
		return Component.translatable(CASE_ARTIFACT_DATIVE, label);
	}

	// The one stage format of the replies, a number and its name: 2 «узнала руку»; a player artifact's stage above the
	// named ones (up to 15) is the number alone
	public static Component stageValue(int stage) {
		if (stage > Masters.MAX_STAGE) return Component.literal(Integer.toString(stage));
		return Component.translatable(STAGE_NAMED, stage, Texts.stage(stage));
	}

	public static Component master() {
		return Component.translatable(ARG_MASTER);
	}

	public static Component targetOrAll() {
		return Component.translatable(ARG_TARGET_OR_ALL, Texts.TARGET_ALL);
	}

	public static Component targetOptional() {
		return Component.translatable(ARG_TARGET_OPT);
	}

	public static Component player() {
		return Component.translatable(ARG_PLAYER);
	}

	public static Component playerOptional() {
		return Component.translatable(ARG_PLAYER_OPT);
	}

	public static Component stage() {
		return Component.translatable(ARG_STAGE);
	}

	public static Component number() {
		return Component.translatable(ARG_NUMBER);
	}

	public static Component counterOptional() {
		return Component.translatable(ARG_COUNTER_OPT);
	}

	// «[reissue]»: an optional command word
	public static Component optional(String word) {
		return Component.translatable(ARG_OPTIONAL, word);
	}
}
