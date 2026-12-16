package dev.veldar.crafting;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;

import dev.veldar.fx.Mote;
import dev.veldar.fx.VeldarSound;

/** One short accent per successful transition, never on menu refresh or chunk load. */
final class StationEffects {
	private StationEffects() {
	}

	static void play(ServerLevel level, BlockPos pos, double height, VeldarSound cue, Mote mote, int count) {
		double x = pos.getX() + .5;
		double y = pos.getY() + height;
		double z = pos.getZ() + .5;
		level.playSound(null, x, y, z, cue.event(), SoundSource.BLOCKS, .58F, 1F);
		level.sendParticles(mote, x, y, z, count, .21, .09, .21, .022);
	}
}
