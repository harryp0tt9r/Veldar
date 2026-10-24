package dev.veldar.trail;

import java.util.UUID;

import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * One short mark of a power in the world (docs/MASTER_POWERS.md «Следы в мире»): a Падучая now, a trail, a thread, smoke or
 * a waymark later. It is a point in server memory, not a block and not an entity. The owner is whoever placed it, power
 * and kind say what it is (kind is a sub-kind of the power: «small» and «big» for a Падучая), level and pos say where. start
 * and end are ticks of the server's tick counter (TrailMemory.setClock): the mark is alive while the clock is under end. id
 * is unique inside one server run and grows with every mark placed, so it also orders the marks by age.
 */
public record Mark(long id, UUID owner, Identifier power, String kind, ResourceKey<Level> level, Vec3 pos, long start, long end) {
	public boolean alive(long now) {
		return now < end;
	}

	// Whole ticks the mark has left at now, 0 when it is gone
	public long left(long now) {
		return Math.max(0L, end - now);
	}
}
