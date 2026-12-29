package io.opencelium.execution.script;

import java.util.List;
import java.util.Map;

public final class ScriptForm {

	/** Stored workflows hold this key, so it must not change. */
	public static final String KEY = "$oc_script";

	private ScriptForm() {
	}

	public static boolean isScript(Object value) {
		return value instanceof Map<?, ?> object && object.containsKey(KEY);
	}

	/** A save limits the levels of a workflow, so the recursion ends. */
	public static boolean isIn(Object value) {
		return isScript(value) || switch (value) {
			case Map<?, ?> object -> object.values().stream().anyMatch(ScriptForm::isIn);
			case List<?> list -> list.stream().anyMatch(ScriptForm::isIn);
			case null, default -> false;
		};
	}

}
