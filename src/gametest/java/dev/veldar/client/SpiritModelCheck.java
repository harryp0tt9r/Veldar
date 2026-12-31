package dev.veldar.client;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;

import dev.veldar.master.Masters;
import dev.veldar.shrine.DryWindSpirit.Phase;

/** Reuse one baked model, just like the render dispatcher does across entities and passes. */
public final class SpiritModelCheck {
	private SpiritModelCheck() {}

	public static void verify() {
		var model = new DryWindModel();
		var state = new DryWindRenderer.State();
		var shapes = new HashSet<List<List<Float>>>();
		for (var master : Masters.all()) {
			String id = master.id().getPath();
			state.master = id;
			for (boolean glow : new boolean[]{false, true}) {
				var texture = DryWindRenderer.texture(id, glow);
				check(Minecraft.getInstance().getResourceManager().getResource(texture).isPresent(), "Missing " + texture);
			}
			var torso = model.root().getChild(id.equals("dry_wind") ? "body" : id);
			var idle = pose(model, state, torso, Phase.WAITING);
			check(model.root().getChild("body").visible == id.equals("dry_wind"), id + " mask");
			for (String rig : MasterRig.NAMES) {
				check(model.root().getChild(rig).visible == rig.equals(id), id + " overlaps " + rig);
			}

			var boxes = new ArrayList<List<Float>>();
			torso.visit(new PoseStack(), (pose, name, index, box) ->
				boxes.add(List.of(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ)));
			check(!boxes.isEmpty() && shapes.add(boxes), id + " geometry");
			var ready = pose(model, state, torso, Phase.WINDUP);
			var hit = pose(model, state, torso, Phase.STRIKE);
			check(!ready.equals(idle) && !hit.equals(ready), id + " attack poses");
			if (id.equals("dry_wind")) {
				var summon = pose(model, state, torso, Phase.SUMMON);
				check(!summon.equals(ready) && !summon.equals(idle), "summon gesture");
				state.summoned = true;
				pose(model, state, torso, Phase.WAITING);
				check(!torso.getChild("cloak").visible && !torso.getChild("streamer").visible, "ash blade shape");
				state.summoned = false;
			}
			check(pose(model, state, torso, Phase.WAITING).equals(idle), id + " pose reset");
			if (id.equals("dry_wind")) check(torso.getChild("cloak").visible, "cloak restored");
		}
		check(shapes.size() == 10, "ten distinct spirits");
	}

	private static List<PartPose> pose(DryWindModel model, DryWindRenderer.State state, ModelPart torso, Phase phase) {
		state.phase = phase;
		state.duration = 24;
		state.elapsed = 18;
		model.setupAnim(state);
		return torso.getAllParts().stream().map(ModelPart::storePose).toList();
	}

	private static void check(boolean ok, String reason) {
		if (!ok) throw new AssertionError(reason);
	}
}
