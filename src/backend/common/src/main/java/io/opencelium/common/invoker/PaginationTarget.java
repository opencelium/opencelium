package io.opencelium.common.invoker;

import java.util.List;
import java.util.Optional;

/**
 * The reader of the {@code field} target of a pagination: the place in the request body that gets the next value. The
 * target gives the names of the parent fields before the name of the field, with {@code .} between them, for example
 * {@code variables.after}. The reader cuts the target at each {@code .}, and each part names a field with a name, from
 * the body down. So a field with {@code .} in its name, an indexed field, and a field below an indexed field or below
 * {@code items}, is never a target: 1 target names at most 1 field. The check of a file and the engine read a target
 * through this class.
 */
public final class PaginationTarget {

	private PaginationTarget() {
	}

	/**
	 * @param field the {@code field} target of a pagination
	 * @return the names of the fields from the body down to the target field, the target field last
	 */
	public static List<String> fieldNames(String field) {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

	/**
	 * @param request the request of the operation of the pagination
	 * @param field   the {@code field} target of the pagination
	 * @return the field of the request body that the target names; empty when the request has no body or the body has
	 *         no such field
	 */
	public static Optional<Field> fieldOf(Request request, String field) {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

}
