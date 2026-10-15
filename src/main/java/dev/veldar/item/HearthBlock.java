package dev.veldar.item;

import net.minecraft.world.level.block.Block;

/**
 * Последний Очаг as a block: lodestone look and feel, immovable, immune to explosions, withers and the dragon (all in
 * its properties and tags). One lit Hearth per server and the break gate come with HearthService in 0.1.13.
 */
public class HearthBlock extends Block {
	public HearthBlock(Properties properties) {
		super(properties);
	}
}
