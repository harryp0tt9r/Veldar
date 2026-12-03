package dev.veldar.command;

import org.jspecify.annotations.Nullable;

import com.mojang.brigadier.exceptions.CommandSyntaxException;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import dev.veldar.access.Reconciler;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.master.MasterDef;
import dev.veldar.master.Masters;
import dev.veldar.text.Texts;

/**
 * What a hand target meets in the main hand of its holder (the sender, or the player of `execute as`), brought up to
 * date by Reconciler first. GENUINE: the registry's own instance of a master; TWIN: a master id with another instance;
 * UNISSUED: a master id with no registry entry; UNKNOWN: an id the table does not know; BLANK: a master's item without
 * veldar:artifact (a vanilla /give, A48), with the registry's entry when that master is issued already (then it can
 * never become the genuine one).
 */
public record HeldItem(ServerPlayer holder, ItemStack stack, Kind kind, @Nullable MasterDef def, @Nullable ArtifactData data,
		@Nullable MasterEntry entry) {
	public enum Kind {
		EMPTY,
		PLAIN,
		PLAYER_ARTIFACT,
		GENUINE,
		TWIN,
		UNISSUED,
		UNKNOWN,
		BLANK
	}

	public static HeldItem of(ServerPlayer holder) {
		ItemStack stack = holder.getMainHandItem();
		if (stack.isEmpty()) return new HeldItem(holder, stack, Kind.EMPTY, null, null, null);
		MasterRegistry registry = MasterRegistry.get(holder.level().getServer());
		Reconciler.reconcile(stack, holder, registry);
		ArtifactData data = Artifacts.data(stack);
		if (data == null) {
			MasterDef blank = Masters.byItem(stack.getItem()).orElse(null);
			if (blank == null) return new HeldItem(holder, stack, Kind.PLAIN, null, null, null);
			return new HeldItem(holder, stack, Kind.BLANK, blank, null, registry.entry(blank.id()));
		}
		if (data.master().isEmpty()) return new HeldItem(holder, stack, Kind.PLAYER_ARTIFACT, null, data, null);
		MasterDef def = Masters.byId(data.master().get()).orElse(null);
		if (def == null) return new HeldItem(holder, stack, Kind.UNKNOWN, null, data, null);
		MasterEntry entry = registry.entry(def.id());
		if (entry == null) return new HeldItem(holder, stack, Kind.UNISSUED, def, data, null);
		return new HeldItem(holder, stack, entry.instance().equals(data.instance()) ? Kind.GENUINE : Kind.TWIN, def, data, entry);
	}

	public Component label() {
		return Artifacts.label(stack);
	}

	/**
	 * Why a command that edits a genuine master or a player artifact refuses what the hand holds: nothing, a plain item,
	 * a twin, an id the table does not know, a master no one owns yet (owner hand makes it genuine), or a blank of a
	 * master issued already (owner hand cannot adopt it: the hint would only repeat the refused command).
	 */
	public CommandSyntaxException refusal() {
		return switch (kind) {
			case EMPTY -> VeldarCommands.failure(CommandTexts.HAND_EMPTY);
			case PLAIN -> VeldarCommands.failure(CommandTexts.HAND_PLAIN);
			case TWIN -> VeldarCommands.failure(CommandTexts.HAND_TWIN, Texts.master(def.id()));
			case UNKNOWN -> VeldarCommands.failure(CommandTexts.HAND_UNKNOWN, data.master().orElseThrow().toString());
			// Only a blank has an entry here: its master is issued already
			case UNISSUED, BLANK -> entry != null
				? VeldarCommands.failure(CommandTexts.HAND_BLANK_ISSUED, Texts.master(def.id()), VeldarCommands.owner(entry.owner().orElse(null)))
				: VeldarCommands.failure(CommandTexts.HAND_UNISSUED, Texts.master(def.id()),
					Texts.cmd(Texts.CMD_OWNER, Texts.TARGET_HAND, CommandTexts.player()));
			case PLAYER_ARTIFACT, GENUINE -> throw new IllegalStateException("no refusal for " + kind);
		};
	}
}
