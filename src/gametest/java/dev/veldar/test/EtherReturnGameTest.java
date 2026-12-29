package dev.veldar.test;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;

import dev.veldar.accessory.Accessories;
import dev.veldar.accessory.AccessorySlots;
import dev.veldar.mana.ManaRules;
import dev.veldar.mana.ManaService;
import dev.veldar.sensitive.EtherReturn;
import dev.veldar.sensitive.SensitiveKind;

public class EtherReturnGameTest {
	@GameTest
	public void returnsToEachOwnerAfterReload(GameTestHelper helper) {
		var first = TestUtil.connect(helper);
		var second = TestUtil.connect(helper);
		try {
			var a = first.player();
			var b = second.player();
			a.setGameMode(GameType.SURVIVAL);
			b.setGameMode(GameType.SURVIVAL);
			var type = SensitiveKind.FACELESS.type();
			var mob = type.create(helper.getLevel(), EntitySpawnReason.COMMAND);
			int full = ManaService.fill(a);
			var belt = b.inventoryMenu.getSlot(AccessorySlots.BELT);
			belt.set(new ItemStack(Accessories.BELT));
			int half = ManaRules.reserve(b) * 50;
			helper.assertValueEqual(ManaService.maxCenti(b) / 2, half + 1000, "the belt raises flask capacity beyond personal reserve");
			ManaService.set(b, half + 17);
			helper.assertTrue(EtherReturn.take(mob, a) == 100, "first sip");
			helper.assertTrue(EtherReturn.take(mob, b) == 17 && EtherReturn.take(mob, b) == 0, "half reserve protected");
			helper.assertTrue(ManaService.centi(a) == full - 100 && ManaService.centi(b) == half, "separate debits");
			var out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, TestUtil.regs(helper));
			mob.saveWithoutId(out);
			var loaded = type.create(helper.getLevel(), EntitySpawnReason.COMMAND);
			loaded.load(TagValueInput.create(ProblemReporter.DISCARDING, TestUtil.regs(helper), out.buildResult()));
			helper.assertTrue(EtherReturn.take(loaded, a) == 100 && EtherReturn.take(loaded, a) == 0, "three sips across reload");
			loaded.kill(helper.getLevel());
			helper.assertTrue(ManaService.centi(a) == full && ManaService.centi(b) == half + 17, "return to owners without a player kill");
		} finally {
			second.leave();
			first.leave();
		}
		helper.succeed();
	}
}
