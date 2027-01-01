package io.opencelium.core.workflow.legacy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.workflow.rules.WorkflowRules;
import io.opencelium.execution.script.ScriptForm;

/// Converts a value of the header, the query or the body of an old request. 1 object is for 1 value.
final class ValueConversion {

	/// The result for a value with a paging value, which the converter removes.
	static final Object PAGING = new Object();

	private static final String PAGING_START = "@{";

	private static final char PAGING_END = '}';

	/// `null` when a paging value removes the full value.
	private final @Nullable Consumer<List<String>> removedFields;

	private final List<String> path;

	private ValueConversion(@Nullable Consumer<List<String>> removedFields, List<String> path) {
		this.removedFields = removedFields;
		this.path = new ArrayList<>(path);
	}

	/// The value of a header or of a query parameter, or `PAGING`.
	static @Nullable Object whole(@Nullable Object value) {
		return new ValueConversion(null, List.of()).converted(value, null);
	}

	/// The fields of a body. A field with a paging value is left out, and `removedFields` gets its path below `path`. The
	/// list is correct only during the call.
	static @Nullable Object fields(Map<?, ?> fields, FieldBindings.@Nullable Target target, List<String> path,
			Consumer<List<String>> removedFields) {
		return new ValueConversion(removedFields, path).converted(fields, target);
	}

	static boolean isPaging(String text) {
		int start = text.indexOf(PAGING_START);
		return start >= 0 && text.indexOf(PAGING_END, start + PAGING_START.length()) >= 0;
	}

	/// A save accepts such an object, and it would make code or an expression of the file a part of the workflow.
	static boolean isMarked(Map<?, ?> object) {
		return object.containsKey(ScriptForm.KEY) || object.containsKey(WorkflowRules.EXPRESSION_KEY);
	}

	static String escaped(String text) {
		return text.replace(WorkflowRules.REFERENCE_START, WorkflowRules.ESCAPED_REFERENCE_START);
	}

	private @Nullable Object converted(@Nullable Object value, FieldBindings.@Nullable Target target) {
		// First: a field binding fills its field, also when the body shows another value there.
		if (target != null && target.isBound()) {
			return target.stopScript();
		}
		return switch (value) {
			case Map<?, ?> object when isMarked(object) -> StopScript.field(StopScript.MARKED_VALUE, null);
			case Map<?, ?> object -> objectOf(object, target);
			case List<?> list -> listOf(list, target);
			case String text -> textOf(text);
			case null, default -> value;
		};
	}

	private Object objectOf(Map<?, ?> object, FieldBindings.@Nullable Target target) {
		Map<String, Object> converted = new LinkedHashMap<>();
		for (Map.Entry<?, ?> entry : object.entrySet()) {
			String name = (String) entry.getKey();
			path.add(name);
			Object value = converted(entry.getValue(), target == null ? null : target.at(name));
			if (value == PAGING && removedFields != null) {
				removedFields.accept(path);
			}
			path.removeLast();
			if (value != PAGING) {
				converted.put(name, value);
			}
			else if (removedFields == null) {
				return PAGING;
			}
		}
		return converted;
	}

	/// A list with a paging value is removed as a whole: without 1 of its elements it has another meaning.
	private @Nullable Object listOf(List<?> list, FieldBindings.@Nullable Target target) {
		List<Object> converted = new ArrayList<>(list.size());
		for (int i = 0; i < list.size(); i++) {
			path.add(String.valueOf(i));
			Object value = converted(list.get(i), target == null ? null : target.at(i));
			path.removeLast();
			if (value == PAGING) {
				// Without the list, the field of a binding in it would be lost.
				return target == null ? PAGING : target.stopScript();
			}
			converted.add(value);
		}
		return converted;
	}

	private static Object textOf(String text) {
		if (isPaging(text)) {
			return PAGING;
		}
		// A text around a reference can be a credential, so only a reference alone is a comment.
		return switch (OldReference.foundIn(text)) {
			case NONE -> escaped(text);
			case ALONE -> StopScript.field(StopScript.A_REFERENCE, text);
			case WITH_TEXT -> StopScript.field(StopScript.A_REFERENCE, null);
		};
	}

}
