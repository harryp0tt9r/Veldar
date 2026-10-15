package dev.veldar.text;

import java.util.List;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;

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

	// Powers (0.1.9), action bar: the stub of an ACTIVE power, a power still cooling down, a memory tier reached
	public static final String STUB = "veldar.msg.stub";
	public static final String COOLDOWN = "veldar.msg.cooldown";
	public static final String MEMORY_TIER = "veldar.msg.memory_tier";

	// Durations: «45 с», «2 мин», «1 мин 30 с»
	public static final String TIME_SECONDS = "veldar.time.seconds";
	public static final String TIME_MINUTES = "veldar.time.minutes";
	public static final String TIME_MINUTES_SECONDS = "veldar.time.minutes_seconds";

	// Every key above, for the lang test
	public static final List<String> KEYS = List.of(PREFIX, DENY, TWIN, BLANK, ARMOR_OFF_DENY, ARMOR_OFF_SILENT, ARMOR_DROP_DENY,
		ARMOR_DROP_SILENT, OWNER_NEW, OWNER_LOST, ALLOWED, DENIED, STAGE_SET, ADMIN_SPLIT, ADMIN_TWIN_SEEN, ADMIN_BLANK_SEEN, STUB, COOLDOWN,
		MEMORY_TIER, TIME_SECONDS, TIME_MINUTES, TIME_MINUTES_SECONDS);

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

	// The in-game name of a master id; an id the table does not know shows as itself
	public static Component master(Identifier id) {
		return Masters.byId(id)
			.<Component>map(def -> Component.translatable(def.nameKey()))
			.orElseGet(() -> Component.literal(id.toString()));
	}

	public static Component player(Grant grant) {
		return Component.literal(grant.name());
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
