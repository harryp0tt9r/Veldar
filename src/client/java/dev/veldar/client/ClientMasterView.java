package dev.veldar.client;

import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

import dev.veldar.access.AccessService;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;
import dev.veldar.master.Masters;
import dev.veldar.net.MasterViewPayload;

/**
 * The client's copy of the master registry, from MasterViewPayload. Tooltips are also built on a background thread
 * (the creative search index), so the view is one immutable map in a volatile field, replaced as a whole on every
 * payload and dropped on disconnect.
 */
public final class ClientMasterView {
	public sealed interface Status {
	}

	// An issued master; the entry holds the live access and stage
	public record Issued(MasterViewPayload.Entry entry) implements Status {
	}

	// An unknown or unissued master ID, or a display stack from an old creative tab
	public record Invalid() implements Status {
	}

	// No view yet (or not a master): the stack's own snapshot is all there is
	public record Unknown() implements Status {
	}

	private static final Status INVALID = new Invalid();
	private static final Status UNKNOWN = new Unknown();

	private static volatile @Nullable Map<Identifier, MasterViewPayload.Entry> view;

	private ClientMasterView() {
	}

	public static void set(MasterViewPayload payload) {
		view = Map.copyOf(payload.entries());
	}

	public static void clear() {
		view = null;
	}

	public static boolean received() {
		return view != null;
	}

	public static Status status(ArtifactData data) {
		Map<Identifier, MasterViewPayload.Entry> current = view;
		if (current == null || data.master().isEmpty()) return UNKNOWN;
		Identifier id = data.master().get();
		if (Masters.byId(id).isEmpty()) return INVALID;
		MasterViewPayload.Entry entry = current.get(id);
		// A view cut at the stream limit says nothing about the ids left out
		if (entry == null && current.size() >= MasterViewPayload.MAX_ENTRIES) return UNKNOWN;
		if (entry == null || (data.isLegacyMasterPreview() && !entry.instance().equals(data.instance()))) return INVALID;
		return new Issued(entry);
	}

	/**
	 * The server's refusal as far as the client can tell (StrangerGuard): a master that does not answer to the player.
	 * Without a view the server alone decides.
	 */
	public static boolean refuses(UUID player, ItemStack stack) {
		if (!AccessService.isMasterStack(stack) || view == null) return false;
		ArtifactData data = Artifacts.data(stack);
		// A blank master answers to nobody
		if (data == null) return true;
		if (data.master().isEmpty()) return !data.isOwner(player) && !data.isAllowed(player);
		return switch (status(data)) {
			case Issued genuine -> !genuine.entry().grants(player);
			case Invalid invalid -> true;
			case Unknown unknown -> false;
		};
	}
}
