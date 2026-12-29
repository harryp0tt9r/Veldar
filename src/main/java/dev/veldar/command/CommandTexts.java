package dev.veldar.command;

import java.util.List;

import net.minecraft.network.chat.Component;

import dev.veldar.master.Masters;
import dev.veldar.text.Texts;

/**
 * Lang keys of the commands (veldar.cmd.*) and of the help (veldar.help.*), and the placeholders a command line shows
 * for its arguments («<вещь>», «[ник]»). Command words come from Texts, so the lines follow the tree. A reply that names
 * a master or an artifact reads «Имя: поле - значение» (user decision of 16.10): no word has to agree with the name.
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
	// A stage with its name: 2 «узнала руку»
	public static final String STAGE_NAMED = "veldar.cmd.stage_named";
	public static final String SUGGEST_HAND = "veldar.cmd.suggest.hand";
	public static final String SUGGEST_ALL = "veldar.cmd.suggest.all";

	// What the main hand holds, when the command needs something else there
	public static final String HAND_EMPTY = "veldar.cmd.hand.empty";
	public static final String HAND_PLAIN = "veldar.cmd.hand.plain";
	public static final String HAND_UNKNOWN = "veldar.cmd.hand.unknown";
	public static final String HAND_UNISSUED = "veldar.cmd.hand.unissued";
	public static final String HAND_BLANK_ISSUED = "veldar.cmd.hand.blank_issued";

	public static final String GIVE_DONE = "veldar.cmd.give.done";
	public static final String GIVE_ISSUED = "veldar.cmd.give.issued";
	public static final String GIVE_ISSUED_UNOWNED = "veldar.cmd.give.issued_unowned";
	public static final String GIVE_HAND = "veldar.cmd.give.hand";
	public static final String GIVE_DEAD = "veldar.cmd.give.dead";
	public static final String GIVE_STAGE_RANGE = "veldar.cmd.give.stage_range";

	public static final String TRANSFER_RECIPIENT = "veldar.cmd.transfer.recipient";
	public static final String TRANSFER_ITEM = "veldar.cmd.transfer.item";
	public static final String TRANSFER_OWNER = "veldar.cmd.transfer.owner";
	public static final String TRANSFER_RECALL = "veldar.cmd.transfer.recall";
	public static final String TRANSFER_FULL = "veldar.cmd.transfer.full";
	public static final String TRANSFER_DONE = "veldar.cmd.transfer.done";

	public static final String FRAME_DONE = "veldar.cmd.frame.done";
	public static final String FRAME_NOT_FRAMEABLE = "veldar.cmd.frame.not_frameable";
	public static final String FRAME_ALREADY = "veldar.cmd.frame.already";
	public static final String FRAME_EMPTY_OTHER = "veldar.cmd.frame.empty_other";

	public static final String OWNER_DONE = "veldar.cmd.owner.done";
	public static final String OWNER_ADOPTED = "veldar.cmd.owner.adopted";
	public static final String OWNER_ADOPTED_UNISSUED = "veldar.cmd.owner.adopted_unissued";
	public static final String OWNER_SAME = "veldar.cmd.owner.same";
	public static final String ALLOW_DONE = "veldar.cmd.allow.done";
	public static final String ALLOW_SAME = "veldar.cmd.allow.same";
	public static final String ALLOW_OWNER = "veldar.cmd.allow.owner";
	public static final String ALLOW_ALL_SAME = "veldar.cmd.allow.all_same";
	public static final String ALLOW_FULL = "veldar.cmd.allow.full";
	public static final String NONE_ISSUED = "veldar.cmd.none_issued";
	public static final String DENY_DONE = "veldar.cmd.deny.done";
	public static final String DENY_OWNER_GONE = "veldar.cmd.deny.owner_gone";
	public static final String DENY_SAME = "veldar.cmd.deny.same";
	public static final String DENY_ALL_SAME = "veldar.cmd.deny.all_same";
	public static final String ACCESS_LIST = "veldar.cmd.access.list";
	public static final String ACCESS_NONE = "veldar.cmd.access.none";
	public static final String ACCESS_OWNER = "veldar.cmd.access.owner";

	public static final String STAGE_DONE = "veldar.cmd.stage.done";
	public static final String STAGE_RANGE = "veldar.cmd.stage.range";
	public static final String STAGE_SAME = "veldar.cmd.stage.same";
	public static final String TUNE_DONE = "veldar.cmd.tune.done";
	public static final String TUNE_SAME = "veldar.cmd.tune.same";
	public static final String TUNE_ALL_DONE = "veldar.cmd.tune.all_done";
	public static final String TUNE_ALL_SAME = "veldar.cmd.tune.all_same";
	public static final String TUNE_ALL_PARTIAL = "veldar.cmd.tune.all_partial";
	public static final String TUNE_UNKNOWN = "veldar.cmd.tune.unknown";
	public static final String TUNE_UNAVAILABLE = "veldar.cmd.tune.unavailable";
	public static final String TUNE_MASTER_ONLY = "veldar.cmd.tune.master_only";
	public static final String MEMORY_DONE = "veldar.cmd.memory.done";
	public static final String MEMORY_COUNTER = "veldar.cmd.memory.counter";
	public static final String MEMORY_NO_ARTIFACT = "veldar.cmd.memory.no_artifact";
	public static final String MEMORY_BAD_COUNTER = "veldar.cmd.memory.bad_counter";
	public static final String MEMORY_FULL = "veldar.cmd.memory.full";
	public static final String COOLDOWN_RESET_DONE = "veldar.cmd.cooldown_reset.done";

	// /veldar mana (0.2.2): the status, the new value, the parts of the reserve, a player who is not online
	public static final String MANA_STATUS = "veldar.cmd.mana.status";
	public static final String MANA_DONE = "veldar.cmd.mana.done";
	public static final String MANA_RESERVE = "veldar.cmd.mana.reserve";
	public static final String MANA_OFFLINE = "veldar.cmd.mana.offline";
	public static final String MANA_STATS_INCOME = "veldar.cmd.mana.stats.income";
	public static final String MANA_STATS_CONSUMABLES = "veldar.cmd.mana.stats.consumables";
	public static final String MANA_STATS_SPENT = "veldar.cmd.mana.stats.spent";
	public static final String MANA_STATS_COMBAT = "veldar.cmd.mana.stats.combat";
	public static final String MANA_STATS_WEAK = "veldar.cmd.mana.stats.weak";
	public static final String MANA_STATS_COLD = "veldar.cmd.mana.stats.cold";
	public static final String MANA_STATS_NONE = "veldar.cmd.mana.stats.none";
	public static final String MANA_GROWTH_SET = "veldar.cmd.mana.growth.set";
	public static final String MANA_GROWTH_CLEARED = "veldar.cmd.mana.growth.cleared";

	// /veldar hearth (0.1.13): where it burns, the item given, the point forgotten
	public static final String HEARTH_STATUS = "veldar.cmd.hearth.status";
	public static final String HEARTH_MISSING = "veldar.cmd.hearth.missing";
	public static final String HEARTH_NONE = "veldar.cmd.hearth.none";
	public static final String HEARTH_GIVEN = "veldar.cmd.hearth.given";
	public static final String HEARTH_CLEARED = "veldar.cmd.hearth.cleared";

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
	public static final String INSTANCE_LOST = "veldar.cmd.instance_lost";
	public static final String LIST_UNKNOWN = "veldar.cmd.list.unknown";

	// The kinds /veldar info tells apart (HeldItem.Kind and an id of the table)
	public static final String KIND_MASTER = "veldar.cmd.info.kind.master";
	public static final String KIND_ARTIFACT = "veldar.cmd.info.kind.artifact";
	public static final String KIND_BLANK = "veldar.cmd.info.kind.blank";
	public static final String KIND_UNISSUED = "veldar.cmd.info.kind.unissued";
	public static final String KIND_LOST = "veldar.cmd.info.kind.lost";
	public static final String KIND_UNKNOWN = "veldar.cmd.info.kind.unknown";

	// Help: the part every player sees, then the admin lines
	public static final String HELP_HEADER = "veldar.help.header";
	public static final String HELP_KEY_X = "veldar.help.key_x";
	public static final String HELP_KEY_Z = "veldar.help.key_z";
	public static final String HELP_KEY_H = "veldar.help.key_h";
	public static final String HELP_TOOLTIP = "veldar.help.tooltip";
	public static final String HELP_TRANSFER = "veldar.help.transfer";
	public static final String HELP_ADMIN = "veldar.help.admin";
	public static final String HELP_GIVE = "veldar.help.give";
	public static final String HELP_FRAME = "veldar.help.frame";
	public static final String HELP_OWNER = "veldar.help.owner";
	public static final String HELP_ALLOW = "veldar.help.allow";
	public static final String HELP_DENY = "veldar.help.deny";
	public static final String HELP_STAGE = "veldar.help.stage";
	public static final String HELP_TUNE = "veldar.help.tune";
	public static final String HELP_ACCESS = "veldar.help.access";
	public static final String HELP_INFO = "veldar.help.info";
	public static final String HELP_MEMORY = "veldar.help.memory";
	public static final String HELP_COOLDOWN_RESET = "veldar.help.cooldown_reset";
	public static final String HELP_HEARTH = "veldar.help.hearth";
	public static final String HELP_MANA = "veldar.help.mana";

	// Placeholders of command lines
	public static final String ARG_MASTER = "veldar.help.arg.master";
	public static final String ARG_TARGET_OR_ALL = "veldar.help.arg.target_or_all";
	public static final String ARG_TARGET_OPT = "veldar.help.arg.target_opt";
	public static final String ARG_PLAYER = "veldar.help.arg.player";
	public static final String ARG_PLAYER_OPT = "veldar.help.arg.player_opt";
	public static final String ARG_STAGE = "veldar.help.arg.stage";
	public static final String ARG_STAGE_OPT = "veldar.help.arg.stage_opt";
	public static final String ARG_TUNING = "veldar.help.arg.tuning";
	public static final String ARG_NUMBER = "veldar.help.arg.number";
	public static final String ARG_COUNTER_OPT = "veldar.help.arg.counter_opt";
	public static final String ARG_OPTIONAL = "veldar.help.arg.optional";
	public static final String ARG_HEARTH = "veldar.help.arg.hearth";
	public static final String ARG_MANA = "veldar.help.arg.mana";

	// Every key above, for the lang test
	public static final List<String> KEYS = List.of(CONSOLE_NICK, PLAYER_ONLY, ONE_PLAYER, UNKNOWN_MASTER, ONE_TARGET, HEARTH, NOT_ISSUED,
		NOBODY, NONE, STAGE_NAMED, SUGGEST_HAND, SUGGEST_ALL, HAND_EMPTY, HAND_PLAIN, HAND_UNKNOWN, HAND_UNISSUED,
		HAND_BLANK_ISSUED, GIVE_DONE, GIVE_ISSUED, GIVE_ISSUED_UNOWNED, GIVE_HAND, GIVE_DEAD, GIVE_STAGE_RANGE,
		TRANSFER_RECIPIENT, TRANSFER_ITEM, TRANSFER_OWNER, TRANSFER_RECALL, TRANSFER_FULL, TRANSFER_DONE,
		FRAME_DONE, FRAME_NOT_FRAMEABLE, FRAME_ALREADY, FRAME_EMPTY_OTHER, OWNER_DONE, OWNER_ADOPTED, OWNER_ADOPTED_UNISSUED, OWNER_SAME,
		ALLOW_DONE, ALLOW_SAME, ALLOW_OWNER, ALLOW_ALL_SAME, ALLOW_FULL, NONE_ISSUED, DENY_DONE, DENY_OWNER_GONE, DENY_SAME, DENY_ALL_SAME,
		ACCESS_LIST, ACCESS_NONE, ACCESS_OWNER, STAGE_DONE, STAGE_RANGE, STAGE_SAME, TUNE_DONE, TUNE_SAME, TUNE_ALL_DONE, TUNE_ALL_SAME,
		TUNE_ALL_PARTIAL, TUNE_UNKNOWN, TUNE_UNAVAILABLE, TUNE_MASTER_ONLY, MEMORY_DONE, MEMORY_COUNTER, MEMORY_NO_ARTIFACT,
		MEMORY_BAD_COUNTER, MEMORY_FULL, COOLDOWN_RESET_DONE, MANA_STATUS, MANA_DONE, MANA_RESERVE, MANA_OFFLINE, MANA_STATS_INCOME, MANA_STATS_CONSUMABLES, MANA_STATS_SPENT, MANA_STATS_COMBAT, MANA_STATS_WEAK, MANA_STATS_COLD, MANA_STATS_NONE,
		MANA_GROWTH_SET, MANA_GROWTH_CLEARED, HEARTH_STATUS, HEARTH_MISSING, HEARTH_NONE, HEARTH_GIVEN, HEARTH_CLEARED,
		INFO_HEADER, INFO_KIND, INFO_IDS, INFO_ID, INFO_STAGE, INFO_SOCKETS, INFO_OWNER, INFO_ALLOWED, INFO_MEMORY, INFO_NOTCHES,
		INFO_SEASON, INFO_INSTANCE, INFO_HOLDER, LIST_HEADER, LIST_ISSUED, LIST_ISSUED_HOLDER, LIST_UNISSUED, LIST_UNKNOWN, INSTANCE_LOST, KIND_LOST, KIND_MASTER,
		KIND_ARTIFACT, KIND_BLANK, KIND_UNISSUED, KIND_UNKNOWN, HELP_HEADER, HELP_KEY_X, HELP_KEY_Z, HELP_KEY_H, HELP_TOOLTIP, HELP_TRANSFER,
		HELP_ADMIN, HELP_GIVE, HELP_FRAME, HELP_OWNER, HELP_ALLOW, HELP_DENY, HELP_STAGE, HELP_TUNE, HELP_ACCESS, HELP_INFO, HELP_MEMORY,
		HELP_COOLDOWN_RESET, HELP_HEARTH, HELP_MANA, ARG_MASTER, ARG_TARGET_OR_ALL, ARG_TARGET_OPT, ARG_PLAYER, ARG_PLAYER_OPT, ARG_STAGE, ARG_STAGE_OPT, ARG_TUNING, ARG_NUMBER,
		ARG_COUNTER_OPT, ARG_OPTIONAL, ARG_HEARTH, ARG_MANA);

	private CommandTexts() {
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

	public static Component stageOptional() {
		return Component.translatable(ARG_STAGE_OPT);
	}

	public static Component tuning() {
		return Component.translatable(ARG_TUNING, Texts.TARGET_ALL);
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

	// «[give [ник]|clear]»: what /veldar hearth takes
	public static Component hearth() {
		return Component.translatable(ARG_HEARTH, Texts.CMD_GIVE, playerOptional(), Texts.CMD_CLEAR);
	}

	// «<ник> [set|add|full|reserve|stats|growth]»: what /veldar mana takes after the word
	public static Component mana() {
		return Component.translatable(ARG_MANA, player(), Texts.CMD_SET, Texts.CMD_ADD, Texts.CMD_FULL, Texts.CMD_RESERVE, Texts.CMD_STATS,
			Texts.CMD_GROWTH);
	}
}
