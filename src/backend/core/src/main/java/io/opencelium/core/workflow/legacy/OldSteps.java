package io.opencelium.core.workflow.legacy;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.workflow.rules.WorkflowRules;

final class OldSteps {

	private static final Pattern NUMBER = Pattern.compile("0|[1-9][0-9]*");

	/// No number has a leading zero, so a longer one is a larger one, also with more digits than a long has.
	private static final Comparator<String> BY_VALUE = Comparator.<String>comparingInt(String::length)
		.thenComparing(Comparator.naturalOrder());

	private OldSteps() {
	}

	/// Each of the 2 containers has its own indexes, and the steps of `fromConnector` come first.
	static List<OldStep> read(@Nullable Object connection) {
		Map<?, ?> containers = objectOf(connection);
		return Stream.of("fromConnector", "toConnector")
			.map(containers::get)
			.filter(Objects::nonNull)
			.flatMap(container -> stepsOf(objectOf(container)).stream())
			.toList();
	}

	/// Each method of the file and of its IFs and LOOPs by its color, also a method with no rule. A color of 2 methods
	/// names neither of them.
	static Map<String, OldStep> methodsByColor(List<OldStep> steps) {
		Map<String, OldStep> methods = new HashMap<>();
		Set<String> repeated = new HashSet<>();
		Deque<OldStep> rest = new ArrayDeque<>(steps);
		while (!rest.isEmpty()) {
			OldStep step = rest.pop();
			rest.addAll(step.steps());
			boolean isMethod = switch (step.kind()) {
				case OPERATION, REQUEST, WEBHOOK, UNKNOWN_METHOD -> true;
				case IF, LOOP, UNKNOWN_OPERATOR -> false;
			};
			String color = step.color();
			if (isMethod && color != null && methods.put(color, step) != null) {
				repeated.add(color);
			}
		}
		methods.keySet().removeAll(repeated);
		return methods;
	}

	private static List<OldStep> stepsOf(Map<?, ?> container) {
		Deque<Indexed> steps = new ArrayDeque<>(Stream
			.concat(entriesOf(container, "methods").map(method -> methodOf(method, container)),
					entriesOf(container, "operators").map(OldSteps::operatorOf))
			.sorted((first, second) -> Arrays.compare(first.numbers(), second.numbers(), BY_VALUE))
			.toList());
		return stepsBelow("", 1, steps);
	}

	/// The sort puts the steps in an IF or a LOOP directly after it. The check of the level ends the recursion.
	private static List<OldStep> stepsBelow(String start, int level, Deque<Indexed> rest) {
		List<OldStep> steps = new ArrayList<>();
		while (!rest.isEmpty() && rest.peek().index().startsWith(start)) {
			Indexed next = rest.poll();
			boolean repeated = !rest.isEmpty() && rest.peek().index().equals(next.index());
			if (repeated || next.numbers().length != level) {
				throw new InvalidOldTemplateException(next.index());
			}
			OldStep step = next.step();
			steps.add(switch (step.kind()) {
				case IF, LOOP -> step.holding(stepsBelow(next.index() + "_", level + 1, rest));
				case OPERATION, REQUEST, WEBHOOK, UNKNOWN_METHOD, UNKNOWN_OPERATOR -> step;
			});
		}
		return steps;
	}

	private static Stream<Map<?, ?>> entriesOf(Map<?, ?> container, String field) {
		Object entries = container.get(field);
		if (entries == null) {
			return Stream.empty();
		}
		if (!(entries instanceof List<?> list)) {
			throw new InvalidOldTemplateException(null);
		}
		return list.stream().map(OldSteps::objectOf);
	}

	/// A method of OpenCelium 5 names its connector. In OpenCelium 4, the connector is the container.
	private static Indexed methodOf(Map<?, ?> method, Map<?, ?> container) {
		OldStep.Kind kind = kindOfAMethod(method.get("methodType"));
		if (method.get("connector") instanceof Map<?, ?> named) {
			return indexed(new OldStep(kind, method, named.get("connectorId"), named.get("invoker"), List.of()));
		}
		Object invoker = container.get("invoker") instanceof Map<?, ?> object ? object.get("name") : null;
		return indexed(new OldStep(kind, method, container.get("connectorId"), invoker, List.of()));
	}

	private static Indexed operatorOf(Map<?, ?> operator) {
		return indexed(new OldStep(kindOfAnOperator(operator.get("type")), operator, null, null, List.of()));
	}

	private static OldStep.Kind kindOfAMethod(@Nullable Object type) {
		if (type == null || "CONNECTOR".equals(type)) {
			return OldStep.Kind.OPERATION;
		}
		if ("HTTP_REQUEST".equals(type)) {
			return OldStep.Kind.REQUEST;
		}
		return "WEBHOOK".equals(type) ? OldStep.Kind.WEBHOOK : OldStep.Kind.UNKNOWN_METHOD;
	}

	private static OldStep.Kind kindOfAnOperator(@Nullable Object type) {
		if ("if".equals(type)) {
			return OldStep.Kind.IF;
		}
		return "loop".equals(type) ? OldStep.Kind.LOOP : OldStep.Kind.UNKNOWN_OPERATOR;
	}

	private static Indexed indexed(OldStep step) {
		if (!(step.fields().get("index") instanceof String index)) {
			throw new InvalidOldTemplateException(null);
		}
		// With the limit, a very long index gives only a few parts.
		String[] numbers = index.split("_", WorkflowRules.ORDER_MAX_LEVELS + 1);
		if (numbers.length > WorkflowRules.ORDER_MAX_LEVELS
				|| !Arrays.stream(numbers).allMatch(number -> NUMBER.matcher(number).matches())) {
			throw new InvalidOldTemplateException(index);
		}
		return new Indexed(index, numbers, step);
	}

	private static Map<?, ?> objectOf(@Nullable Object value) {
		if (!(value instanceof Map<?, ?> object)) {
			throw new InvalidOldTemplateException(null);
		}
		return object;
	}

	private record Indexed(String index, String[] numbers, OldStep step) {

		/// Without the index, which is a text of the file.
		@Override
		public String toString() {
			return "Indexed[step=" + step + "]";
		}

	}

}
