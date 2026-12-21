package dev.veldar.izbornik;

import java.util.List;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;

/** Stable save/wire id. The primary parent is kept for single-parent callers. Journal contains the full atlas and research rules. */
public record Entry(int id, int branch, Item icon, Component title, List<Component> lines,
		List<Integer> links, int requires, int parent, List<Diagram> diagrams) {
	public Entry(int id, int branch, Item icon, Component title, List<Component> lines,
			List<Integer> links, int requires, int parent) {
		this(id, branch, icon, title, lines, links, requires, parent, List.of());
	}

	public Entry {
		lines = List.copyOf(lines);
		links = List.copyOf(links);
		diagrams = List.copyOf(diagrams);
	}
}
