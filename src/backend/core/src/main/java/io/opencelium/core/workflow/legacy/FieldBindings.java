package io.opencelium.core.workflow.legacy;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

/// The field bindings of an old template file. Each one fills a field of the body of a method from a response.
final class FieldBindings {

	private static final String PATH_START = "body.$.";

	private static final String QUOTED_NAME_START = "['";

	private static final String QUOTED_NAME_END = "']";

	private static final int MAX_DIGITS_OF_A_NUMBER = 9;

	private final Map<Map<?, ?>, Target> targetsByMethod = new IdentityHashMap<>();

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
		Map<String, List<OldStep>> methods = methodsByColor(steps);
		list.forEach(binding -> bindings.add(binding, methods));
		return bindings;
	}

	/// The targets in the body of the method, or `null` without one.
	@Nullable Target targetOf(OldStep method) {
		return targetsByMethod.get(method.fields());
	}

	private static Map<String, List<OldStep>> methodsByColor(List<OldStep> steps) {
		Map<String, List<OldStep>> methods = new HashMap<>();
		Deque<OldStep> rest = new ArrayDeque<>(steps);
		while (!rest.isEmpty()) {
			OldStep step = rest.pop();
			rest.addAll(step.steps());
			boolean isMethod = switch (step.kind()) {
				case OPERATION, REQUEST, WEBHOOK, UNKNOWN_METHOD -> true;
				case IF, LOOP, UNKNOWN_OPERATOR -> false;
			};
			if (isMethod && step.fields().get("color") instanceof String color) {
				methods.computeIfAbsent(color, _ -> new ArrayList<>()).add(step);
			}
		}
		return methods;
	}

	private void add(Object binding, Map<String, List<OldStep>> methods) {
		if (!(binding instanceof Map<?, ?> fields && fields.get("to") instanceof List<?> targets)
				|| targets.isEmpty()) {
			throw new InvalidOldTemplateException(null);
		}
		Object script = fields.get("enhancement") instanceof Map<?, ?> enhancement ? enhancement.get("expertCode")
				: null;
		// 1 object for all targets: a copy for each one would need many times the memory of the file.
		Map<String, Object> stopScript = StopScript.field("a field binding", script);
		for (Object target : targets) {
			if (!(target instanceof Map<?, ?> to && to.get("color") instanceof String color)) {
				throw new InvalidOldTemplateException(null);
			}
			// A color of 2 methods names neither of them.
			List<OldStep> named = methods.getOrDefault(color, List.of());
			if (named.size() != 1) {
				throw new InvalidOldTemplateException(null);
			}
			bind(named.getFirst(), to, stopScript);
		}
	}

	private void bind(OldStep method, Map<?, ?> to, Map<String, Object> stopScript) {
		Object fields = bodyFieldsOf(method);
		List<Object> path = "request".equals(to.get("type")) && to.get("field") instanceof String field
				&& field.startsWith(PATH_START) ? pathIn(fields, field.substring(PATH_START.length())) : null;
		// An empty path is the full body, which names a field only in a list.
		if (path == null || path.isEmpty() && !(fields instanceof List)) {
			throw new InvalidOldTemplateException((String) method.fields().get("index"));
		}
		targetsByMethod.computeIfAbsent(method.fields(), _ -> new Target()).bind(path, stopScript);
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

	/// The names and the numbers of the path, `null` when the path does not fit the fields. At a selector that is no
	/// number, and at a selector on a value that is no list, the path ends with the value before it.
	private static @Nullable List<Object> pathIn(@Nullable Object fields, String path) {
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
				int number = numberOf(path.substring(i + 1, end));
				if (number < 0 || !(value instanceof List<?> list)) {
					return steps;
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
		return steps;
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
		if (selector.isEmpty() || !selector.chars().allMatch(digit -> digit >= '0' && digit <= '9')) {
			return -1;
		}
		return selector.length() > MAX_DIGITS_OF_A_NUMBER ? Integer.MAX_VALUE : Integer.parseInt(selector);
	}

	/// The fields of 1 body that the bindings fill, as a tree of the names and the numbers of their paths.
	static final class Target {

		private final Map<Object, Target> below = new HashMap<>();

		private @Nullable Map<String, Object> stopScript;

		private boolean bound;

		@Nullable Target at(Object step) {
			return below.get(step);
		}

		/// True when a binding fills this value itself, and not only a value in it.
		boolean isBound() {
			return bound;
		}

		/// The stop script of the last binding that fills this value or a value in it.
		@Nullable Map<String, Object> stopScript() {
			return stopScript;
		}

		private void bind(List<Object> path, Map<String, Object> script) {
			Target target = this;
			for (Object step : path) {
				target.stopScript = script;
				target = target.below.computeIfAbsent(step, _ -> new Target());
			}
			target.stopScript = script;
			target.bound = true;
		}

	}

}
