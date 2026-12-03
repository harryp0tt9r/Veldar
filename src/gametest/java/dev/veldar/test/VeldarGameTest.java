package dev.veldar.test;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Blocks;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;

import dev.veldar.Veldar;

// Server game tests: run on every `./gradlew build`
public class VeldarGameTest {
	// The mod is loaded on the test server and builds ids in its own namespace
	@GameTest
	public void modLoaded(GameTestHelper helper) {
		helper.assertTrue(FabricLoader.getInstance().isModLoaded(Veldar.MOD_ID), Component.literal("veldar is not loaded"));
		helper.assertValueEqual("veldar:probe", Veldar.id("probe").toString(), Component.literal("Veldar.id"));
		helper.succeed();
	}

	// The test structure works: a placed block can be read back
	@GameTest
	public void placeBlock(GameTestHelper helper) {
		helper.setBlock(1, 1, 1, Blocks.STONE);
		helper.assertBlockPresent(Blocks.STONE, 1, 1, 1);
		helper.succeed();
	}
}
