package io.opencelium.core.workflow.legacy;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.script.ScriptForm;

/// The field bindings of an old template file. Each one fills a field of the body of a method from a response.
final class FieldBindings {

	private static final String PATH_START = "body.$.";

	private static final String QUOTED_NAME_START = "['";

	private static final String QUOTED_NAME_END = "']";

	private static final int MAX_DIGITS_OF_A_NUMBER = 9;

	private final Map<Map<?, ?>, Target> targetsByMethod = new IdentityHashMap<>();

	/// By identity: the code of a converted script is 1 object for each binding, and 2 old codes can give equal new
	/// codes.
	private final Map<Object, OldFieldBinding> bindingsByCode = new IdentityHashMap<>();

	private FieldBindings() {
	}

	static FieldBindings read(@Nullable Object connection, List<OldStep> steps) {
		FieldBindings bindings = new FieldBindings();
		Object entries = connection instanceof Map<?, ?> containers ? containers.get("fieldBinding") : null;
		if (entries == null) {
			return bindings;
		}
		// Another form could hide a binding, and the body would keep a value that the run must not send.
		if (!(entries instanceof List<?> list)) {
			throw new InvalidOldTemplateException(null);
		}
		Map<String, OldStep> methods = OldSteps.methodsByColor(steps);
		list.forEach(entry -> bindings.add(entry, methods));
		return bindings;
	}

	/// The targets in the body of the method, or `null` without one.
	@Nullable Target targetOf(OldStep method) {
		return targetsByMethod.get(method.fields());
	}

	/// The binding of a converted script, or `null` for each other value.
	@Nullable OldFieldBinding ofTheCode(@Nullable Object value) {
		return value instanceof Map<?, ?> field && field.get(ScriptForm.KEY) instanceof Map<?, ?> script
				? bindingsByCode.get(script.get(StopScript.CODE)) : null;
	}

	/// An old part of a method with the bindings that fill its body, for the nodes that a stop script names.
	static Object withBindings(Object oldPart, @Nullable Target target) {
		return target == null ? oldPart : List.of(oldPart, target.bindings);
	}

	private void add(Object entry, Map<String, OldStep> methods) {
		if (!(entry instanceof Map<?, ?> fields && fields.get("to") instanceof List<?> targets) || targets.isEmpty()) {
			throw new InvalidOldTemplateException(null);
		}
		// 1 object for all targets: a stop script for each one would need many times the memory of the file.
		OldFieldBinding binding = OldFieldBinding.of(fields);
		OldScript script = binding.script();
		if (script != null) {
			bindingsByCode.put(script.code(), binding);
		}
		for (Object target : targets) {
			if (!(target instanceof Map<?, ?> to && to.get("color") instanceof String color)) {
				throw new InvalidOldTemplateException(null);
			}
			OldStep named = methods.get(color);
			if (named == null) {
				throw new InvalidOldTemplateException(null);
			}
			bind(named, to, binding);
		}
	}

	private void bind(OldStep method, Map<?, ?> to, OldFieldBinding binding) {
		if (!("request".equals(to.get("type")) && to.get("field") instanceof String field
				&& field.startsWith(PATH_START))) {
			throw noFieldOf(method);
		}
		Object fields = bodyFieldsOf(method);
		if (fields == null) {
			throw new IncompleteOldTemplateException(method);
		}
		Place place = placeIn(fields, field.substring(PATH_START.length()));
		// An empty path is the full body, which names a field only in a list.
		if (place == null || place.path().isEmpty() && !(fields instanceof List)) {
			throw noFieldOf(method);
		}
		targetsByMethod.computeIfAbsent(method.fields(), _ -> new Target()).bind(place, binding);
	}

	private static InvalidOldTemplateException noFieldOf(OldStep method) {
		return new InvalidOldTemplateException((String) method.fields().get("index"));
	}

	private static @Nullable Object bodyFieldsOf(OldStep method) {
		if (!(method.fields().get("request") instanceof Map<?, ?> request
				&& request.get("body") instanceof Map<?, ?> body)) {
			return null;
		}
		Object fields = body.get("fields");
		// A body of the type array shows the fields of 1 element, and its paths start with a selector.
		return "array".equals(body.get("type")) && fields instanceof Map ? List.of(fields) : fields;
	}

	/// Null when the path does not fit the fields. At a selector that is no number, and at a selector on a value that is
	/// no list, the path ends with the value before it.
	private static @Nullable Place placeIn(Object fields, String path) {
		List<Object> steps = new ArrayList<>();
		Object value = fields;
		int i = 0;
		while (i < path.length()) {
			boolean quoted = path.startsWith(QUOTED_NAME_START, i);
			if (!quoted && path.charAt(i) == '[') {
				int end = path.indexOf(']', i);
				if (end < 0) {
					return null;
				}
				String selector = path.substring(i + 1, end);
				int number = numberOf(selector);
				if (number < 0 || !(value instanceof List<?> list)) {
					// 1 value cannot stand for some elements of a list. A text there can stand for each element.
					boolean takesAValue = end == path.length() - 1 && OldPath.isEachElement(selector)
							&& !(value instanceof List);
					return new Place(steps, takesAValue);
				}
				if (number >= list.size()) {
					return null;
				}
				value = list.get(number);
				steps.add(number);
				i = end + 1;
			}
			else {
				int start = quoted ? i + QUOTED_NAME_START.length() : i;
				int end = quoted ? path.indexOf(QUOTED_NAME_END, start) : endOfName(path, start);
				if (end < 0 || end == start && !quoted) {
					return null;
				}
				String name = path.substring(start, end);
				if (!(value instanceof Map<?, ?> object && object.containsKey(name))) {
					return null;
				}
				value = object.get(name);
				steps.add(name);
				i = quoted ? end + QUOTED_NAME_END.length() : end;
			}
			if (i < path.length() && path.charAt(i) == '.') {
				i++;
				if (i == path.length()) {
					return null;
				}
			}
			else if (i < path.length() && path.charAt(i) != '[') {
				return null;
			}
		}
		return new Place(steps, true);
	}

	private static int endOfName(String path, int start) {
		int end = start;
		while (end < path.length() && path.charAt(end) != '.' && path.charAt(end) != '[') {
			end++;
		}
		return end;
	}

	/// -1 for a selector that is no number. A very long number is after the end of each list.
	private static int numberOf(String selector) {
		if (!OldPath.isNumber(selector)) {
			return -1;
		}
		return selector.length() > MAX_DIGITS_OF_A_NUMBER ? Integer.MAX_VALUE : Integer.parseInt(selector);
	}

	/// The names and the numbers down to the value that a binding fills. `takesAValue` is false when 1 value cannot
	/// stand there.
	private record Place(List<Object> path, boolean takesAValue) {

		/// Without the path, which repeats texts of the file.
		@Override
		public String toString() {
			return "Place[takesAValue=" + takesAValue + "]";
		}

	}

	/// The fields of 1 body that the bindings fill, as a tree of the names and the numbers of their paths.
	static final class Target {

		private final Map<Object, Target> below = new HashMap<>();

		/// The bindings that fill this value or a value in it, in the order of the file.
		private final List<OldFieldBinding> bindings = new ArrayList<>(1);

		private @Nullable OldFieldBinding binding;

		private boolean bound;

		@Nullable Target at(Object step) {
			return below.get(step);
		}

		/// True when a binding fills this value itself, and not only a value in it.
		boolean isBound() {
			return bound;
		}

		/// The binding that gives this value its content, or null when it gets the stop script. The content would lose
		/// another binding that fills this value or a value in it, and no warning would show it.
		@Nullable OldFieldBinding binding() {
			return below.isEmpty() ? binding : null;
		}

		/// The stop script of this value has the form of the one of the last binding.
		List<OldFieldBinding> bindings() {
			return bindings;
		}

		private void bind(Place place, OldFieldBinding binding) {
			Target target = this;
			for (Object step : place.path()) {
				target.add(binding);
				target = target.below.computeIfAbsent(step, _ -> new Target());
			}
			target.add(binding);
			target.binding = place.takesAValue() && !target.bound ? binding : null;
			target.bound = true;
		}

		/// The targets of 1 binding come one after the other, so a look at the last one keeps each binding 1 time.
		private void add(OldFieldBinding filling) {
			if (bindings.isEmpty() || bindings.getLast() != filling) {
				bindings.add(filling);
			}
		}

	}

}
