package io.opencelium.execution.script;

import java.util.List;
import java.util.Map;

/**
 * Finds the scripts that give a value in the JSON of a node: the value of a field, the condition of an IF or the items of
 * a LOOP. Such a script is an object with the key {@value #KEY}, whose value holds the code and the inputs. A text with
 * the characters of the key is no script. A script node is no such object: its node type tells that it is a script.
 */
public final class ScriptForm {

	/** The key of a script that gives a value. */
	public static final String KEY = "$oc_script";

	private ScriptForm() {
	}

	/** @return {@code true} only for the object of a script itself, and not for a value with a script in it */
	public static boolean isScript(Object value) {
		return value instanceof Map<?, ?> object && object.containsKey(KEY);
	}

	/**
	 * A save limits the levels of a workflow, so the recursion has a limit too.
	 *
	 * @param value a JSON value of a node, or the JSON object of the node itself
	 * @return {@code true} when the value is a script or has one in it, at each depth
	 */
	public static boolean isIn(Object value) {
		return isScript(value) || switch (value) {
			case Map<?, ?> object -> object.values().stream().anyMatch(ScriptForm::isIn);
			case List<?> list -> list.stream().anyMatch(ScriptForm::isIn);
			case null, default -> false;
		};
	}

}
