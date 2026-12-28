package dev.veldar.command;

import org.jspecify.annotations.Nullable;

import com.mojang.brigadier.exceptions.CommandSyntaxException;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import dev.veldar.access.AccessService;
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
 * date by Reconciler first. ISSUED: a registered master; UNISSUED: a master id with no registry entry; UNKNOWN:
 * an id the table does not know; BLANK: a master's item without veldar:artifact or an old creative preview.
 */
public record HeldItem(ServerPlayer holder, ItemStack stack, Kind kind, @Nullable MasterDef def, @Nullable ArtifactData data,
		@Nullable MasterEntry entry) {
	public enum Kind {
		EMPTY,
		PLAIN,
		PLAYER_ARTIFACT,
		ISSUED,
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
		MasterEntry entry = AccessService.originalMasterEntry(stack, data, registry);
		if (entry == null) {
			MasterEntry primary = registry.entry(def.id());
			return primary == null ? new HeldItem(holder, stack, Kind.UNISSUED, def, data, null)
				: new HeldItem(holder, stack, Kind.BLANK, def, null, primary);
		}
		return new HeldItem(holder, stack, Kind.ISSUED, def, data, entry);
	}

	public Component label() {
		return Artifacts.label(stack);
	}

	/**
	 * Explains why a held item cannot be edited or suggests adoption for an unissued master.
	 */
	public CommandSyntaxException refusal() {
		return switch (kind) {
			case EMPTY -> VeldarCommands.failure(CommandTexts.HAND_EMPTY);
			case PLAIN -> VeldarCommands.failure(CommandTexts.HAND_PLAIN);
			case UNKNOWN -> VeldarCommands.failure(CommandTexts.HAND_UNKNOWN, data.master().orElseThrow().toString());
			// Only a blank has an entry here: its master is issued already
			case UNISSUED, BLANK -> entry != null
				? VeldarCommands.failure(CommandTexts.HAND_BLANK_ISSUED, Texts.master(def.id()), VeldarCommands.owner(entry.owner().orElse(null)))
				: VeldarCommands.failure(CommandTexts.HAND_UNISSUED, Texts.master(def.id()),
					Texts.cmd(Texts.CMD_OWNER, Texts.TARGET_HAND, CommandTexts.player()));
			case PLAYER_ARTIFACT, ISSUED -> throw new IllegalStateException("no refusal for " + kind);
		};
	}
}
