package dev.veldar.client;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;

import dev.veldar.master.Masters;
import dev.veldar.shrine.DryWindSpirit.Attack;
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
				var texture = DryWindRenderer.texture(state, glow);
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
			if (id.equals("windfall") || id.equals("storm_petrel")) {
				var flare = torso.getChild("flare");
				check(!flare.visible, id + " premature flare");
				var emerge = pose(model, state, torso, Phase.EMERGE);
				var recover = pose(model, state, torso, Phase.RECOVER);
				check(new HashSet<>(List.of(idle, emerge, ready, hit, recover)).size() == 5, id + " encounter gestures");
				state.secondPhase = true;
				var transition = pose(model, state, torso, Phase.TRANSITION);
				check(flare.visible && !transition.equals(idle), id + " transition");
				pose(model, state, torso, Phase.PURSUE);
				check(flare.visible, id + " lost second phase");
				if (id.equals("windfall")) {
					state.phase = Phase.STRIKE;
					state.duration = 23;
					state.elapsed = 0;
					model.setupAnim(state);
					float front = torso.yRot;
					state.elapsed = 17;
					model.setupAnim(state);
					check(Math.abs(torso.yRot - front - Math.PI) < .001, "axe impacts face opposite sectors");
				} else {
					float spread = flare.getChild("l").zRot;
					state.phase = Phase.STRIKE;
					state.duration = 10;
					state.elapsed = 4;
					model.setupAnim(state);
					check(flare.getChild("l").zRot < spread * .25F, "courier folds sails in flight");
				}
				state.secondPhase = false;
				pose(model, state, torso, Phase.WAITING);
				check(!flare.visible, id + " stale second phase");
			}
			if (id.equals("dry_wind")) {
				var summon = pose(model, state, torso, Phase.SUMMON);
				check(!summon.equals(ready) && !summon.equals(idle), "summon gesture");
				state.secondPhase = true;
				var planted = pose(model, state, torso, Phase.TRANSITION);
				check(!planted.equals(summon) && torso.getChild("cinders").visible, "planted blade and flared mantle");
				var preparations = new HashSet<List<PartPose>>();
				var strikes = new HashSet<List<PartPose>>();
				for (Attack attack : Attack.values()) {
					state.attack = attack;
					check(preparations.add(pose(model, state, torso, Phase.WINDUP)), attack + " preparation");
					check(strikes.add(pose(model, state, torso, Phase.STRIKE)), attack + " strike");
					check(torso.getChild("cinders").visible, "phase two mantle persists");
				}
				state.attack = Attack.SWEEP;
				state.secondPhase = false;
				state.summoned = true;
				for (boolean glow : new boolean[]{false, true}) {
					var texture = DryWindRenderer.texture(state, glow);
					check(Minecraft.getInstance().getResourceManager().getResource(texture).isPresent(), "Missing " + texture);
				}
				pose(model, state, torso, Phase.WAITING);
				check(!torso.getChild("cloak").visible && !torso.getChild("streamer").visible, "ash blade shape");
				check(!torso.getChild("cinders").visible && torso.getChild("wisps").visible, "helper silhouette");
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
