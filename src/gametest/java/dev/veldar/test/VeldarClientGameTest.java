package dev.veldar.test;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

// Client game tests: `./gradlew runClientGameTest` locally, `runProductionClientGameTest` in CI.
// Screenshots go to the run directory, see the README.
@SuppressWarnings("UnstableApiUsage")
public class VeldarClientGameTest implements FabricClientGameTest {
	@Override
	public void runTest(ClientGameTestContext context) {
		try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
			singleplayer.getConnection().waitForChunksRender();
			context.takeScreenshot("veldar-world");
		}
	}
}
