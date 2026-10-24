package dev.veldar.test;

import java.util.concurrent.locks.LockSupport;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;

/**
 * Entities a test spawns in a chunk that level.getChunk has only just made are not always findable at once. getChunk returns when
 * the chunk is generated, but the step that makes its entity sections accessible (Visibility.fromFullChunkStatus, javap 26.3) is a
 * main-thread task that may still be queued, and until it has run Level.getEntities does not list what stands there: an arrow flies
 * through a mob in such a chunk, and the marks of the Обход miss it. The world runs that task between ticks; a test that spawns and
 * looks in one synchronous step runs it itself.
 */
final class EntityAccess {
	private EntityAccess() {
	}

	/** Whether a search of the world round the entity finds it, the way an arrow's or a mark's search does. */
	static boolean listed(ServerLevel level, Entity entity) {
		return level.getEntities((Entity) null, entity.getBoundingBox().inflate(0.1), found -> found == entity).contains(entity);
	}

	/** Runs the chunk source's queued tasks until the entity is findable (at most ten seconds), then asserts that it is. */
	static void await(GameTestHelper helper, ServerLevel level, Entity entity) {
		ServerChunkCache chunks = level.getChunkSource();
		long deadline = System.nanoTime() + 10_000_000_000L;
		while (!listed(level, entity) && System.nanoTime() < deadline) {
			if (!chunks.pollTask()) LockSupport.parkNanos(1_000_000L);
		}
		helper.assertTrue(listed(level, entity), "the " + entity.getType().toShortString() + " at " + entity.blockPosition().toShortString() + " can be found by a search of the world");
	}
}
