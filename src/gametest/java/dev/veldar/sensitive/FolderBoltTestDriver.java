package dev.veldar.sensitive;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

public final class FolderBoltTestDriver {
	private FolderBoltTestDriver() {
	}

	public static void launchAcross(ServerLevel level, SensitiveMob folder, Vec3 impact) {
		FolderBolt.launch(level, folder, impact.add(-.55, 0, 0), new Vec3(1, 0, 0));
	}
}
