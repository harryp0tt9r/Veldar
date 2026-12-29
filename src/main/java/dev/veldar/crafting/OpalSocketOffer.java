package dev.veldar.crafting;

import java.util.Objects;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import dev.veldar.access.AccessService;
import dev.veldar.access.Reconciler;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.ArtifactSchema;
import dev.veldar.artifact.Artifacts;
import dev.veldar.artifact.OpalData;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.item.VeldarComponents;
import dev.veldar.item.VeldarItems;
import dev.veldar.master.Masters;
import dev.veldar.recall.Recall;

/** The three workbench inputs and the issuance revision used to compute one display result. */
record OpalSocketOffer(int gearSlot, ItemStack gear, int tongsSlot, ItemStack tongs, int opalSlot, ItemStack opal,
		Identifier master, MasterEntry entry, Optional<OpalData> next) {

	static boolean mayPlaceMaster(ItemStack stack) {
		ArtifactData data = Artifacts.data(stack);
		return data != null && data.master().flatMap(Masters::byId).filter(def -> stack.is(def.item())).isPresent();
	}

	static @Nullable OpalSocketOffer find(WorkbenchGrid grid, ServerPlayer player) {
		int gear = -1;
		int tongs = -1;
		int opal = -1;
		for (int slot = 0; slot < grid.getContainerSize(); slot++) {
			ItemStack stack = grid.getItem(slot);
			if (stack.isEmpty()) continue;
			if (stack.getCount() != 1 && !stack.is(VeldarItems.OPAL)) return null;
			if (stack.is(VeldarItems.OPAL_TONGS) && tongs == -1 && stack.getDamageValue() < stack.getMaxDamage()
					&& StationRecipe.isOrdinary(stack)) tongs = slot;
			else if (stack.is(VeldarItems.OPAL) && opal == -1 && StationRecipe.isOrdinary(stack)) opal = slot;
			else if (gear == -1 && mayPlaceMaster(stack)) gear = slot;
			else return null;
		}
		if (gear == -1 || tongs == -1) return null;
		ItemStack item = grid.getItem(gear);
		ArtifactData data = Artifacts.data(item);
		if (data.schema() > ArtifactSchema.CURRENT || data.isLegacyMasterPreview()) return null;
		Identifier master = data.master().orElseThrow();
		var registry = MasterRegistry.get(player.level().getServer());
		MasterEntry entry = AccessService.originalMasterEntry(item, data, registry);
		if (entry == null || !entry.isOwner(player.getUUID()) || Recall.pending(master, data.instance())) return null;
		if (entry.opal().isPresent() != (opal == -1)) return null;
		ItemStack loose = opal == -1 ? ItemStack.EMPTY : grid.getItem(opal);
		Optional<OpalData> next = loose.isEmpty() ? Optional.empty() : Optional.of(OpalData.fromItem(loose));
		if (next.isPresent() && OpalData.typeOfMaster(master).filter(next.orElseThrow()::fits).isEmpty()) return null;
		return new OpalSocketOffer(gear, item.copy(), tongs, grid.getItem(tongs).copy(), opal, loose.copy(), master, entry, next);
	}

	ItemStack result() {
		if (next.isEmpty()) return entry.opal().orElseThrow().toItem();
		ItemStack result = gear.copy();
		var data = Artifacts.data(result).withSchema(ArtifactSchema.CURRENT)
			.withRegistry(entry.owner(), entry.allowed(), entry.stage(), entry.revision() + 1)
			.withUpgrades(next.orElseThrow().tuning());
		result.set(VeldarComponents.ARTIFACT, data);
		result.set(VeldarComponents.OPAL, next.orElseThrow());
		return result;
	}

	boolean sameInputs(OpalSocketOffer other) {
		return gearSlot == other.gearSlot && tongsSlot == other.tongsSlot && opalSlot == other.opalSlot
			&& master.equals(other.master) && entry.instance().equals(other.entry.instance())
			&& entry.revision() == other.entry.revision() && Objects.equals(entry.opal(), other.entry.opal())
			&& ItemStack.matches(gear, other.gear) && ItemStack.matches(tongs, other.tongs) && ItemStack.matches(opal, other.opal);
	}

	boolean commit(WorkbenchGrid grid, ServerPlayer player) {
		var registry = MasterRegistry.get(player.level().getServer());
		if (!registry.changeOpal(master, entry, next)) return false;
		if (next.isPresent()) {
			grid.setItem(gearSlot, ItemStack.EMPTY);
			grid.removeItem(opalSlot, 1);
		} else {
			ItemStack live = grid.getItem(gearSlot);
			Reconciler.reconcile(live, player, registry);
			grid.setItem(gearSlot, live);
		}
		int damage = tongs.getDamageValue() + 1;
		ItemStack worn = tongs.copy();
		worn.setDamageValue(damage);
		grid.setItem(tongsSlot, damage >= tongs.getMaxDamage() ? ItemStack.EMPTY : worn);
		return true;
	}
}
