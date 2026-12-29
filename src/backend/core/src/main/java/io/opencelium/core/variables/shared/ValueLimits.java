package io.opencelium.core.variables.shared;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import io.opencelium.core.tenant.json.StoredJson;

final class ValueLimits {

	static final int MAX_LEVELS = 100;

	private static final char NUL = '\0';

	private ValueLimits() {
	}

	static Optional<FieldProblem> firstProblem(Object value) {
		return firstProblem(value, 1);
	}

	/** The search stops at the first level below the last one, so the recursion has a limit too. */
	private static Optional<FieldProblem> firstProblem(Object value, int level) {
		return switch (value) {
			case Map<?, ?> _, List<?> _ when level > MAX_LEVELS -> Optional.of(FieldProblem.OUTSIDE_LIMITS);
			case Map<?, ?> object -> object.entrySet()
				.stream()
				.map(entry -> problemOfKey((String) entry.getKey()).or(() -> firstProblem(entry.getValue(), level + 1)))
				.flatMap(Optional::stream)
				.findFirst();
			case List<?> list -> list.stream()
				.map(each -> firstProblem(each, level + 1))
				.flatMap(Optional::stream)
				.findFirst();
			case Number number when !StoredJson.keepsNumber(number) -> Optional.of(FieldProblem.OUTSIDE_LIMITS);
			case String text when !StoredJson.keepsText(text) -> Optional.of(FieldProblem.WRONG_FORM);
			case null, default -> Optional.empty();
		};
	}

	/** The database keeps the character U+0000 in a text, but not in a key. */
	private static Optional<FieldProblem> problemOfKey(String key) {
		if (key.indexOf(NUL) >= 0) {
			return Optional.of(FieldProblem.CONTROL_CHARACTER);
		}
		return StoredJson.keepsText(key) ? Optional.empty() : Optional.of(FieldProblem.WRONG_FORM);
	}

}
