package io.opencelium.common.invoker;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public final class PaginationTarget {

	/** Nothing escapes it, so a field with this character in its name can be no target. */
	private static final char SEPARATOR = '.';

	private PaginationTarget() {
	}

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

	/** Without a list of the names, because a target can be a text of megabytes with many dots. */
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

	private static int endOfName(String field, int start) {
		int separator = field.indexOf(SEPARATOR, start);
		return separator < 0 ? field.length() : separator;
	}

}
