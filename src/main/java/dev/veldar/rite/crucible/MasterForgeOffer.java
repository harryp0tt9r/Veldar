package dev.veldar.rite.crucible;

import java.util.List;

import org.jspecify.annotations.Nullable;

import dev.veldar.artifact.OpalData;
import dev.veldar.item.MasterForgePart;
import dev.veldar.item.VeldarItems;
import dev.veldar.master.MasterDef;
import dev.veldar.master.Masters;
import dev.veldar.shrine.MasterImprint;
import net.minecraft.world.item.ItemStack;

record MasterForgeOffer(MasterDef master, OpalData opal) {
	static @Nullable MasterForgeOffer find(ItemStack blank, List<ItemStack> offerings, ItemStack result) {
		if (!blank.is(VeldarItems.MASTER_BLANK) || offerings.size() != 2 || result.getCount() != 1) return null;
		var id = blank.get(MasterImprint.MASTER);
		if (id == null) return null;
		MasterDef master = Masters.byId(id).filter(MasterForgePart::supported).orElse(null);
		if (master == null || !result.is(master.item())) return null;
		ItemStack hilt = offerings.getFirst();
		ItemStack core = offerings.getLast();
		if (hilt.is(VeldarItems.OPAL)) {
			core = hilt;
			hilt = offerings.getLast();
		}
		if (!hilt.is(VeldarItems.SWORD_HILT) || !core.is(VeldarItems.OPAL)) return null;
		OpalData opal = OpalData.fromItem(core);
		if (opal.charge() != OpalData.FULL || OpalData.typeOfMaster(id).filter(opal::fits).isEmpty()) return null;
		return new MasterForgeOffer(master, opal);
	}
}
