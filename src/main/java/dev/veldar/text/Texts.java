package dev.veldar.text;

import java.util.List;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import dev.veldar.artifact.Grant;
import dev.veldar.master.Masters;

/**
 * Texts the server sends: every one is a translatable key of the mod's lang file (the client has the mod, so it
 * resolves them; the server's own copy resolves them for the log). Chat lines carry the prefix «[Наследие]» (D16).
 */
public final class Texts {
	public static final String PREFIX = "veldar.prefix";

	// Refusals of a master that does not answer to the player (A45), action bar
	public static final String DENY = "veldar.msg.deny";
	public static final String TWIN = "veldar.msg.twin";
	public static final String BLANK = "veldar.msg.blank";
	// A worn master that does not answer slips off: into the inventory, or to the feet when it is full
	public static final String ARMOR_OFF_DENY = "veldar.msg.armor_off.deny";
	public static final String ARMOR_OFF_SILENT = "veldar.msg.armor_off.silent";
	public static final String ARMOR_DROP_DENY = "veldar.msg.armor_drop.deny";
	public static final String ARMOR_DROP_SILENT = "veldar.msg.armor_drop.silent";

	// Registry changes told to the players they concern, chat
	public static final String OWNER_NEW = "veldar.msg.owner_new";
	public static final String OWNER_LOST = "veldar.msg.owner_lost";
	public static final String ALLOWED = "veldar.msg.allowed";
	public static final String DENIED = "veldar.msg.denied";
	public static final String STAGE_SET = "veldar.msg.stage_set";

	// Admin channel
	public static final String ADMIN_SPLIT = "veldar.admin.split";
	public static final String ADMIN_TWIN_SEEN = "veldar.admin.twin_seen";
	public static final String ADMIN_BLANK_SEEN = "veldar.admin.blank_seen";
	// A reload of the power files that had errors (0.2.1): their count, details in the log
	public static final String ADMIN_POWER_TABLE_ERRORS = "veldar.admin.power_table_errors";

	// Powers (0.1.9), action bar: the stub of an ACTIVE power, a power still cooling down, a memory tier reached
	public static final String STUB = "veldar.msg.stub";
	public static final String COOLDOWN = "veldar.msg.cooldown";
	public static final String MEMORY_TIER = "veldar.msg.memory_tier";
	// A power that is silent in combat (0.2.3), action bar
	public static final String SILENT_IN_COMBAT = "veldar.msg.silent_in_combat";

	// Ether (0.2.2), action bar: a power that costs more than the player holds (in a merged Z line the short form, and one
	// folded part «Имена: мало эфира» when the line has three parts or more), a work power that would eat the Ether kept for an
	// event or a reaction (short form without the amount in a merged line), a passive that fell under its line; and the
	// line of a master item's tooltip (the flask is drawn since 0.2.5)
	public static final String NO_MANA = "veldar.msg.no_mana";
	public static final String NO_MANA_SHORT = "veldar.msg.no_mana_short";
	public static final String NO_MANA_FOLDED = "veldar.msg.no_mana_folded";
	public static final String REMAINDER = "veldar.msg.remainder";
	public static final String REMAINDER_SHORT = "veldar.msg.remainder_short";
	public static final String DRIP_WEAK = "veldar.msg.drip_weak";
	public static final String MANA_LINE = "veldar.mana.line";

	// Набат and «Долг Ложа» (0.2.6), action bar: the rescue as both sides read it, the other two ways out of the edge, the debt
	// laid on and paid (the edge itself and the rescuer's palm are signs since 0.2.5); and the death messages
	// of the two damage types (the key is death.attack.<message_id>, and with .player added when the dead one has a kill credit:
	// the types carry no entity, so vanilla asks for the credited killer)
	public static final String TOCSIN_RESCUED = "veldar.tocsin.rescued";
	public static final String TOCSIN_RESCUED_BY = "veldar.tocsin.rescued_by";
	public static final String TOCSIN_RECOVERED = "veldar.tocsin.recovered";
	public static final String TOCSIN_EXPIRED = "veldar.tocsin.expired";
	public static final String LODGE_APPLIED = "veldar.lodge.applied";
	public static final String LODGE_PAID = "veldar.lodge.paid";
	public static final String DEATH_DEBT = "death.attack.veldar.debt";
	public static final String DEATH_DEBT_PLAYER = "death.attack.veldar.debt.player";
	public static final String DEATH_OATH = "death.attack.veldar.oath";
	public static final String DEATH_OATH_PLAYER = "death.attack.veldar.oath.player";

	// Подхват (0.2.8): the death message of the ring's damage type (it names the owner as its cause, so vanilla fills %2$s with
	// him and never asks for a .player form); how many ordinary Падучие the owner has is a sign since 0.2.5
	public static final String DEATH_STAR_RING = "death.attack.veldar.star_ring";

	// Ров (0.2.10), action bar: the refusals that spend nothing (no ground in the aim, the first column cannot be cut) and the
	// line where a cut ended short, «Ров: камень, 5 из 8»; and the words of the reasons a cut stops for
	public static final String TRENCH_NO_GROUND = "veldar.trench.no_ground";
	public static final String TRENCH_FIRST = "veldar.trench.first";
	public static final String TRENCH_STOP = "veldar.trench.stop";
	public static final String TRENCH_STONE = "veldar.trench.reason.stone";
	public static final String TRENCH_ORE = "veldar.trench.reason.ore";
	public static final String TRENCH_LOGS = "veldar.trench.reason.logs";
	public static final String TRENCH_LIQUID = "veldar.trench.reason.liquid";
	public static final String TRENCH_BUILT = "veldar.trench.reason.built";
	public static final String TRENCH_CHEST = "veldar.trench.reason.chest";
	public static final String TRENCH_BED = "veldar.trench.reason.bed";
	public static final String TRENCH_PATH = "veldar.trench.reason.path";
	public static final String TRENCH_HEARTH = "veldar.trench.reason.hearth";
	public static final String TRENCH_CLAIM = "veldar.trench.reason.claim";
	public static final String TRENCH_PEOPLE = "veldar.trench.reason.people";
	public static final String TRENCH_CLIFF = "veldar.trench.reason.cliff";
	// The death obelisk (0.2.7): the guard of grave/ObeliskGuards closes both its halves to every power of the node
	public static final String TRENCH_OBELISK = "veldar.trench.reason.obelisk";
	public static final List<String> TRENCH_KEYS = List.of(TRENCH_NO_GROUND, TRENCH_FIRST, TRENCH_STOP, TRENCH_STONE, TRENCH_ORE, TRENCH_LOGS,
		TRENCH_LIQUID, TRENCH_BUILT, TRENCH_CHEST, TRENCH_BED, TRENCH_PATH, TRENCH_HEARTH, TRENCH_CLAIM, TRENCH_PEOPLE, TRENCH_CLIFF, TRENCH_OBELISK);

	// Key presses (0.1.10), action bar: a stage too low for the power, a held artifact without a power on the key, no worn
	// armor with a power on Z, a toggle flipped; chat: the admin's hint after a refusal (master, player artifact)
	public static final String STAGE = "veldar.msg.stage";
	public static final String NO_POWER = "veldar.msg.no_power";
	public static final String NO_ARMOR = "veldar.msg.no_armor";
	// The toggle lines carry the sign's name (PowerDef.toggleName): «Подруб: включён», «Отвод: выключен»
	public static final String TOGGLE_ON = "veldar.msg.toggle_on";
	public static final String TOGGLE_OFF = "veldar.msg.toggle_off";
	public static final String DENY_HINT = "veldar.msg.deny_hint";
	public static final String DENY_HINT_HAND = "veldar.msg.deny_hint_hand";

	// Protections (0.1.12): refusal notices to the player who clicked (ProtectionNotice), the Hearth item named itself, and
	// the admin report of a protected stack brought back from the void (VoidRescue)
	public static final String PROTECT_CONTAINER = "veldar.protect.container";
	public static final String PROTECT_CONTAINER_HEARTH = "veldar.protect.container_hearth";
	public static final String PROTECT_MODIFY = "veldar.protect.modify";
	public static final String PROTECT_MODIFY_HEARTH = "veldar.protect.modify_hearth";
	public static final String PROTECT_MERGE = "veldar.protect.merge";
	public static final String ADMIN_VOID_RESCUE = "veldar.admin.void_rescue";
	public static final String ADMIN_VOID_RESCUE_HEARTH = "veldar.admin.void_rescue_hearth";

	// Последний Очаг (0.1.13), chat: to the player who lit it, was refused a second one, could not put out another's, put it
	// out; to the keeper when someone else put it out. Admin reports of lighting and putting out. Dimension names: the
	// three vanilla ones (any other dimension shows its id)
	public static final String HEARTH_LIT = "veldar.hearth.lit";
	public static final String HEARTH_BURNING = "veldar.hearth.burning";
	public static final String HEARTH_FOREIGN = "veldar.hearth.foreign";
	public static final String HEARTH_UNLIT = "veldar.hearth.unlit";
	public static final String HEARTH_END = "veldar.hearth.end";
	public static final String HEARTH_OUT = "veldar.hearth.out";
	public static final String HEARTH_OUT_KEEPER = "veldar.hearth.out_keeper";
	public static final String ADMIN_HEARTH_LIT = "veldar.admin.hearth_lit";
	public static final String ADMIN_HEARTH_OUT = "veldar.admin.hearth_out";
	public static final String DIMENSION = "veldar.dimension";
	public static final List<String> DIMENSION_KEYS = List.of(dimensionKey(Level.OVERWORLD), dimensionKey(Level.NETHER),
		dimensionKey(Level.END));

	// Disconnect reasons of the version handshake (VersionCheck)
	public static final String VERSION_MISSING = "veldar.version.missing";
	public static final String VERSION_MISMATCH = "veldar.version.mismatch";

	// Durations: «45 с», «2 мин», «1 мин 30 с»
	public static final String TIME_SECONDS = "veldar.time.seconds";
	public static final String TIME_MINUTES = "veldar.time.minutes";
	public static final String TIME_MINUTES_SECONDS = "veldar.time.minutes_seconds";

	// Key mappings of the client (VeldarKeys): their category, H (the third power, 0.2.4: it keeps the id of the first reserve
	// key so bindings saved before survive) and the reserve keys O and P (A1)
	public static final String KEY_CATEGORY = "key.category.veldar.main";
	public static final String KEY_THIRD = "key.veldar.reserve_1";
	public static final String KEY_RESERVE_2 = "key.veldar.reserve_2";
	public static final String KEY_RESERVE_3 = "key.veldar.reserve_3";

	// Command words (A61: one root, subcommands): the tree (command/VeldarCommands) and every text that shows a command
	// use these same strings, so a hint or a help line cannot drift from the tree
	public static final String CMD_ROOT = "veldar";
	public static final String CMD_HELP = "help";
	public static final String CMD_GIVE = "give";
	public static final String CMD_FRAME = "frame";
	public static final String CMD_OWNER = "owner";
	public static final String CMD_ALLOW = "allow";
	public static final String CMD_DENY = "deny";
	public static final String CMD_STAGE = "stage";
	public static final String CMD_ACCESS = "access";
	public static final String CMD_INFO = "info";
	public static final String CMD_LIST = "list";
	public static final String CMD_MEMORY = "memory";
	public static final String CMD_COOLDOWN_RESET = "cooldown-reset";
	// The Hearth's subcommand and its clear (0.1.13); give is the give above
	public static final String CMD_HEARTH = "hearth";
	public static final String CMD_CLEAR = "clear";
	public static final String CMD_DEV = "dev";
	// The flask's settings, a command of the player's own client (0.2.5): /veldar hud <что> <значение>
	public static final String CMD_HUD = "hud";
	// The Ether command (0.2.2): /veldar mana <ник> [set <число>|add <число>|full|reserve]
	public static final String CMD_MANA = "mana";
	public static final String CMD_SET = "set";
	public static final String CMD_ADD = "add";
	public static final String CMD_FULL = "full";
	public static final String CMD_RESERVE = "reserve";
	public static final String REISSUE = "reissue";
	public static final String TARGET_ALL = "all";
	public static final String TARGET_HAND = "hand";

	// Every key above, for the lang test
	public static final List<String> KEYS = List.of(PREFIX, DENY, TWIN, BLANK, ARMOR_OFF_DENY, ARMOR_OFF_SILENT, ARMOR_DROP_DENY,
		ARMOR_DROP_SILENT, OWNER_NEW, OWNER_LOST, ALLOWED, DENIED, STAGE_SET, ADMIN_SPLIT, ADMIN_TWIN_SEEN, ADMIN_BLANK_SEEN, ADMIN_POWER_TABLE_ERRORS, STUB, COOLDOWN,
		MEMORY_TIER, SILENT_IN_COMBAT, TOCSIN_RESCUED, TOCSIN_RESCUED_BY, TOCSIN_RECOVERED, TOCSIN_EXPIRED, LODGE_APPLIED,
		LODGE_PAID, DEATH_DEBT, DEATH_DEBT_PLAYER, DEATH_OATH, DEATH_OATH_PLAYER, DEATH_STAR_RING, NO_MANA, NO_MANA_SHORT, NO_MANA_FOLDED, REMAINDER, REMAINDER_SHORT, DRIP_WEAK, MANA_LINE, STAGE, NO_POWER, NO_ARMOR, TOGGLE_ON, TOGGLE_OFF, DENY_HINT, DENY_HINT_HAND, PROTECT_CONTAINER, PROTECT_CONTAINER_HEARTH,
		PROTECT_MODIFY, PROTECT_MODIFY_HEARTH, PROTECT_MERGE, ADMIN_VOID_RESCUE, ADMIN_VOID_RESCUE_HEARTH, HEARTH_LIT, HEARTH_BURNING,
		HEARTH_FOREIGN, HEARTH_UNLIT, HEARTH_END, HEARTH_OUT, HEARTH_OUT_KEEPER, ADMIN_HEARTH_LIT, ADMIN_HEARTH_OUT, VERSION_MISSING, VERSION_MISMATCH, TIME_SECONDS,
		TIME_MINUTES, TIME_MINUTES_SECONDS, KEY_CATEGORY, KEY_THIRD, KEY_RESERVE_2, KEY_RESERVE_3);

	private Texts() {
	}

	// «[Наследие] » in gold, then the body
	public static MutableComponent prefixed(Component body) {
		MutableComponent prefix = Component.literal("[").append(Component.translatable(PREFIX)).append("] ").withStyle(ChatFormatting.GOLD);
		return Component.empty().append(prefix).append(body);
	}

	public static MutableComponent notice(String key, Object... args) {
		return prefixed(Component.translatable(key, args));
	}

	/**
	 * A subcommand as a player types it, «/veldar sub arg arg», in white. An argument is a plain word (an id, a nickname,
	 * all, hand, reissue) or a placeholder component from the lang file («<ник>»); a click puts everything before the
	 * first placeholder into the chat box. Command words, ids and nicknames reach lang lines only this way, as arguments
	 * (no Latin in lang values).
	 */
	public static MutableComponent cmd(String sub, Object... args) {
		StringBuilder typed = new StringBuilder("/").append(CMD_ROOT).append(' ').append(sub);
		MutableComponent line = Component.literal(typed.toString());
		boolean words = true;
		for (Object arg : args) {
			if (arg instanceof Component placeholder) {
				line.append(" ").append(placeholder);
				if (words) typed.append(' ');
				words = false;
			} else {
				line.append(" " + arg);
				if (words) typed.append(' ').append(arg);
			}
		}
		String click = typed.toString();
		return line.withStyle(style -> style.withColor(ChatFormatting.WHITE).withClickEvent(new ClickEvent.SuggestCommand(click)));
	}

	// The in-game name of a master id; an id the table does not know shows as itself
	public static Component master(Identifier id) {
		return Masters.byId(id)
			.<Component>map(def -> Component.translatable(def.nameKey()))
			.orElseGet(() -> Component.literal(id.toString()));
	}

	public static Component player(Grant grant) {
		return Component.literal(grant.name());
	}

	// A dimension by name: «Верхний мир», «Нижний мир», «Край»; a dimension of a data pack or a mod by its id
	public static Component dimension(ResourceKey<Level> dimension) {
		return Component.translatableWithFallback(dimensionKey(dimension), dimension.identifier().toString());
	}

	public static String dimensionKey(ResourceKey<Level> dimension) {
		return dimension.identifier().toLanguageKey(DIMENSION);
	}

	public static Component stage(int stage) {
		return Component.translatableWithFallback("veldar.stage." + stage, Integer.toString(stage));
	}

	// Ticks as whole seconds rounded up: «45 с», «2 мин», «1 мин 30 с»
	public static MutableComponent duration(int ticks) {
		int seconds = (int) ((Math.max(0L, ticks) + 19) / 20);
		int minutes = seconds / 60;
		int rest = seconds % 60;
		if (minutes == 0) return Component.translatable(TIME_SECONDS, rest);
		if (rest == 0) return Component.translatable(TIME_MINUTES, minutes);
		return Component.translatable(TIME_MINUTES_SECONDS, minutes, rest);
	}
}
