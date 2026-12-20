package dev.veldar.izbornik;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import dev.veldar.Veldar;
import dev.veldar.crystal.CrystalKind;
import dev.veldar.item.VeldarItems;

public final class Knowledge {
	public static final int LEAVES = 1;
	public static final int LOGS = 2;
	public static final int PLANKS = 4;
	public static final int CRYSTAL = 8;
	public static final int MORION = 16;
	public static final int AMBER = 32;
	public static final int JACINTH = 64;
	public static final int SERPENTINE = 128;
	public static final int CUTTING = CRYSTAL | MORION | AMBER | JACINTH | SERPENTINE;
	public static final int POWDER = 256;
	public static final int VELADIUM = 512;
	public static final int CRUCIBLE = 1024;
	private static final int ALL_SAMPLES = LEAVES | LOGS | PLANKS | CUTTING | POWDER | VELADIUM | CRUCIBLE;
	private static final int PERSONALITIES = 5;
	private static final int LAST_LEGACY_NODE = 3;
	static final int LAST_BOOKMARK = 119;
	private static final int UNSET = -1;

	private record State(int samples, int personality, boolean memory, int bookmark, boolean sensitive) {
		private static final State EMPTY = new State(0, UNSET, false, UNSET, false);
		private static final Codec<State> CODEC = RecordCodecBuilder.create(instance -> instance.group(
			Codec.intRange(0, ALL_SAMPLES).optionalFieldOf("samples", 0).forGetter(State::samples),
			Codec.intRange(UNSET, PERSONALITIES - 1).optionalFieldOf("personality", UNSET).forGetter(State::personality),
			Codec.BOOL.optionalFieldOf("guard_sign", false).forGetter(State::memory),
			Codec.intRange(UNSET, LAST_BOOKMARK).optionalFieldOf("bookmark", UNSET).forGetter(State::bookmark),
			Codec.BOOL.optionalFieldOf("sensitive_observation", false).forGetter(State::sensitive)
		).apply(instance, State::new));
	}

	private static final AttachmentType<State> ATTACHMENT = AttachmentRegistry.create(Veldar.id("izbornik_knowledge"),
		builder -> builder.persistent(State.CODEC).copyOnDeath());

	private Knowledge() {
	}

	public static void init() {
		// Load the class before the server reads player attachments.
	}

	private static State state(Player player) {
		return player.getAttachedOrElse(ATTACHMENT, State.EMPTY);
	}

	public static int samples(Player player) {
		return state(player).samples();
	}

	public static int sample(ItemStack stack) {
		if (stack.isEmpty()) return 0;
		if (stack.is(ItemTags.LEAVES)) return LEAVES;
		if (stack.is(ItemTags.LOGS)) return LOGS;
		if (stack.is(ItemTags.PLANKS)) return PLANKS;
		if (stack.is(CrystalKind.ROCK_CRYSTAL.shard())) return CRYSTAL;
		if (stack.is(CrystalKind.MORION.shard())) return MORION;
		if (stack.is(CrystalKind.AMBER.shard())) return AMBER;
		if (stack.is(CrystalKind.JACINTH.shard())) return JACINTH;
		if (stack.is(CrystalKind.SERPENTINE.shard())) return SERPENTINE;
		if (stack.is(VeldarItems.CRYSTAL_POWDER)) return POWDER;
		if (stack.is(VeldarItems.VELADIUM_INGOT)) return VELADIUM;
		return stack.is(VeldarItems.CRUCIBLE) ? CRUCIBLE : 0;
	}

	public static void study(ServerPlayer player, int mask) {
		State old = state(player);
		int updated = old.samples() | (mask & ALL_SAMPLES);
		if (updated != old.samples()) {
			player.setAttached(ATTACHMENT, new State(updated, old.personality(), old.memory(), old.bookmark(), old.sensitive()));
		}
	}

	public static int personality(Player player) {
		return state(player).personality();
	}

	public static void open(ServerPlayer player) {
		State old = state(player);
		if (old.personality() == UNSET) {
			player.setAttached(ATTACHMENT, new State(old.samples(), player.getRandom().nextInt(PERSONALITIES), old.memory(), old.bookmark(), old.sensitive()));
		}
	}

	public static boolean memory(Player player) {
		return state(player).memory();
	}

	/** Called by the authored encounter after the player inspects its guard sign. */
	public static void inspectGuardSign(ServerPlayer player) {
		State old = state(player);
		if (!old.memory()) {
			player.setAttached(ATTACHMENT, new State(old.samples(), old.personality(), true, old.bookmark(), old.sensitive()));
		}
	}

	public static boolean sensitive(Player player) {
		return state(player).sensitive();
	}

	/** Records the player’s first encounter with a Sensitive mob. */
	public static void observeSensitive(ServerPlayer player) {
		State old = state(player);
		if (!old.sensitive()) {
			player.setAttached(ATTACHMENT, new State(old.samples(), old.personality(), old.memory(), old.bookmark(), true));
		}
	}

	public static int bookmark(Player player) {
		return Journal.canonical(state(player).bookmark());
	}

	static boolean canBookmark(Player player, int node) {
		return Journal.bookmarkable(node) && (node != Journal.ENCOUNTER || sensitive(player));
	}

	public static void bookmark(ServerPlayer player, int node) {
		if (node != UNSET && !canBookmark(player, node)) return;
		State old = state(player);
		if (node != old.bookmark()) {
			player.setAttached(ATTACHMENT, new State(old.samples(), old.personality(), old.memory(), node, old.sensitive()));
		}
	}

	public static boolean canCut(int samples) {
		return (samples & CUTTING) == CUTTING;
	}

	public static boolean unlocked(int mask, int node) {
		if (node < 0 || node > LAST_LEGACY_NODE) return false;
		int required = (1 << (node + 1)) - 1;
		return (mask & required) == required;
	}
}
