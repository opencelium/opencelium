package io.opencelium.execution.path;

import java.util.Objects;

/**
 * The paths of the pagination of an operation. Each of them names 1 place in the response of a page.
 *
 * @param items the path of the page array in the body
 * @param total the path of the number of all elements; {@code null} when the pagination has none
 * @param more  the path of the value that tells if a next page exists; {@code null} when the pagination has none
 * @param next  the path of the cursor or of the URL of the next page; {@code null} when the pages do not give the next
 *              value
 */
public record PagePaths(InvokerPath items, InvokerPath total, InvokerPath more, InvokerPath next) {

	/** @throws IllegalArgumentException when a path is not definite, or when the page array is not in the body */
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
