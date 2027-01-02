package io.opencelium.core.workflow.legacy;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.workflow.rules.OpenPlaceCause;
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

	private final ReferenceConversion references;

	private final ResultSize size;

	private ValueConversion(@Nullable Consumer<List<String>> removedFields, List<String> path,
			ReferenceConversion references) {
		this.removedFields = removedFields;
		this.path = new ArrayList<>(path);
		this.references = references;
		this.size = references.size();
	}

	/// The value of a header or of a query parameter, or `PAGING`.
	static @Nullable Object whole(@Nullable Object value, ReferenceConversion references) {
		return new ValueConversion(null, List.of(), references).converted(value, null);
	}

	/// The fields of a body. A field with a paging value is left out, and `removedFields` gets its path below `path`. The
	/// list is correct only during the call.
	static @Nullable Object fields(Map<?, ?> fields, FieldBindings.@Nullable Target target, List<String> path,
			Consumer<List<String>> removedFields, ReferenceConversion references) {
		return new ValueConversion(removedFields, path, references).converted(fields, target);
	}

	/// An `@` directly before a reference is a part of the text, for example of an address.
	static boolean isPaging(String text) {
		int start = text.indexOf(PAGING_START);
		if (start < 0) {
			return false;
		}
		BitSet references = new BitSet();
		OldReference.readText(text).forEach(reference -> references.set(reference.start()));
		while (start >= 0 && references.get(start + 1)) {
			start = text.indexOf(PAGING_START, start + 1);
		}
		return start >= 0 && text.indexOf(PAGING_END, start + PAGING_START.length()) >= 0;
	}

	/// A save accepts such an object, and it would make code or an expression of the file a part of the workflow.
	static boolean isMarked(Map<?, ?> object) {
		return object.containsKey(ScriptForm.KEY) || object.containsKey(WorkflowRules.EXPRESSION_KEY);
	}

	private @Nullable Object converted(@Nullable Object value, FieldBindings.@Nullable Target target) {
		// First: a field binding fills its field, also when the body shows another value there.
		if (target != null && target.isBound()) {
			return size.add(boundValueOf(target));
		}
		return switch (value) {
			case Map<?, ?> object when isMarked(object) ->
				size.add(references.nodeLines().stopScript(OpenPlaceCause.OTHER, null, object));
			case Map<?, ?> object -> objectOf(object, target);
			case List<?> list -> listOf(list, target);
			case String text -> textOf(text);
			case null, default -> size.add(value);
		};
	}

	/// Each reference is a text of its own for each target: the LOOPs around the reader change it.
	private Object boundValueOf(FieldBindings.Target target) {
		OldFieldBinding binding = target.binding();
		if (binding != null) {
			try {
				Object value = binding.valueFor(references::valueOf);
				if (value != null) {
					return references.nodeLines().keep(value, binding);
				}
			}
			catch (NoRuleException _) {
				// The stop script examines each reference of the binding.
			}
		}
		return references.stopScriptOf(target, null);
	}

	private Object objectOf(Map<?, ?> object, FieldBindings.@Nullable Target target) {
		Map<String, Object> converted = new LinkedHashMap<>();
		long before = size.mark();
		for (Map.Entry<?, ?> entry : object.entrySet()) {
			String name = (String) entry.getKey();
			path.add(name);
			Object value = converted(entry.getValue(), target == null ? null : target.at(name));
			if (value == PAGING && removedFields != null) {
				removedFields.accept(path);
			}
			path.removeLast();
			if (value != PAGING) {
				converted.put(size.add(name), value);
			}
			else if (removedFields == null) {
				size.resetTo(before);
				return PAGING;
			}
		}
		return converted;
	}

	/// A list with a paging value is removed as a whole: without 1 of its elements it has another meaning.
	private @Nullable Object listOf(List<?> list, FieldBindings.@Nullable Target target) {
		// Before the first element: the size would not count the stop scripts of the elements, because they go with the
		// list, and very many of them would fill the memory.
		if (target != null && hasAPagingValue(list, target)) {
			// Without the list, the field of a binding in it would be lost.
			return size.add(references.stopScriptOf(target, list));
		}
		List<Object> converted = new ArrayList<>(list.size());
		long before = size.mark();
		for (int i = 0; i < list.size(); i++) {
			path.add(String.valueOf(i));
			Object value = converted(list.get(i), target == null ? null : target.at(i));
			path.removeLast();
			if (value == PAGING) {
				size.resetTo(before);
				return PAGING;
			}
			converted.add(value);
		}
		return converted;
	}

	/// True when the conversion of an element would give `PAGING`. A list with a field binding in it gives a stop script.
	private static boolean hasAPagingValue(List<?> list, FieldBindings.@Nullable Target target) {
		for (int i = 0; i < list.size(); i++) {
			FieldBindings.Target below = target == null ? null : target.at(i);
			Object element = list.get(i);
			if (element instanceof String text && (below == null || !below.isBound()) && isPaging(text)
					|| element instanceof List<?> inner && below == null && hasAPagingValue(inner, null)) {
				return true;
			}
		}
		return false;
	}

	private @Nullable Object textOf(String text) {
		if (isPaging(text)) {
			return PAGING;
		}
		Object converted;
		try {
			converted = references.nodeLines().keep(references.valueOf(text), text);
		}
		catch (NoRuleException _) {
			converted = StopScript.ofAReference(text, references);
		}
		return size.add(converted);
	}

}
