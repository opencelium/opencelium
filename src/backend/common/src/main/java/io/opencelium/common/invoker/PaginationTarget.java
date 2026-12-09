package io.opencelium.common.invoker;

import java.util.ArrayList;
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

	private static final char SEPARATOR = '.';

	private PaginationTarget() {
	}

	/**
	 * @param field the {@code field} target of a pagination
	 * @return the names of the fields from the body down to the target field, the target field last
	 */
	public static List<String> fieldNames(String field) {
		List<String> names = new ArrayList<>();
		int start = 0;
		int end;
		do {
			end = endOfName(field, start);
			names.add(field.substring(start, end));
			start = end + 1;
		}
		while (end < field.length());
		return List.copyOf(names);
	}

	/**
	 * The walk cuts the target one name at a time, without a list of the names, and it stops at the first name that no
	 * field has: a target can be a text of megabytes with many {@code .}.
	 *
	 * @param request the request of the operation of the pagination
	 * @param field   the {@code field} target of the pagination
	 * @return the field of the request body that the target names; empty when the request has no body or the body has
	 *         no such field
	 */
	public static Optional<Field> fieldOf(Request request, String field) {
		Body body = request.schema();
		if (body == null) {
			return Optional.empty();
		}
		List<Field> level = body.fields();
		int start = 0;
		while (true) {
			int end = endOfName(field, start);
			Field named = named(level, field, start, end);
			if (named == null) {
				return Optional.empty();
			}
			if (end == field.length()) {
				return Optional.of(named);
			}
			level = named.fields();
			start = end + 1;
		}
	}

	/**
	 * @param fields the fields of 1 level, from the body down; {@code null} when the level has none
	 * @param target the {@code field} target
	 * @param start  the index in the target where the name starts
	 * @param end    the index in the target after the name
	 * @return the field of the level that has a name and no index, and has the name; {@code null} when there is none,
	 *         also for an empty name
	 */
	private static Field named(List<Field> fields, String target, int start, int end) {
		if (fields == null || start == end) {
			return null;
		}
		for (Field candidate : fields) {
			String name = candidate.name();
			if (candidate.index() == null && name != null && name.length() == end - start
					&& target.startsWith(name, start)) {
				return candidate;
			}
		}
		return null;
	}

	/** @return the index of the first {@code .} at or after the start, and the length of the target when it has none */
	private static int endOfName(String field, int start) {
		int separator = field.indexOf(SEPARATOR, start);
		return separator < 0 ? field.length() : separator;
	}

}
