package io.opencelium.execution.path;

import java.util.Objects;

public record PagePaths(InvokerPath items, InvokerPath total, InvokerPath more, InvokerPath next) {

	public PagePaths {
		Objects.requireNonNull(items, "items");
		if (items.source() != PathSource.BODY || !isDefiniteOrMissing(items) || !isDefiniteOrMissing(total)
				|| !isDefiniteOrMissing(more) || !isDefiniteOrMissing(next)) {
			throw new IllegalArgumentException("A path of a pagination names 1 place, and the page array is in the body.");
		}
	}

	private static boolean isDefiniteOrMissing(InvokerPath path) {
		return path == null || path.isDefinite();
	}

}
