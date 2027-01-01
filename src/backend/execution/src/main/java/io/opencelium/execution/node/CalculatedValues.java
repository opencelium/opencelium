package io.opencelium.execution.node;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.path.RunJson;

/// The values that 1 fill of a node with `retry` or `split` calculates, as 1 JSON text. A later process gives them to
/// its fill, so that it calculates none again and sends the same ones.
final class CalculatedValues {

	private static final String VALUES = "values";

	/// The values of each element of a list from a description of 1 element.
	private static final String ELEMENTS = "elements";

	private static final String OF_THE_RUN = "v";

	private static final String TEXT = "t";

	private static final String TEXT_OF_THE_NODE = "n";

	private static final String TEXT_OF_THE_RUN = "r";

	private final NodeFields fields;

	/// `null` without a text of an earlier process.
	private final @Nullable Map<?, ?> earlier;

	private final List<List<Object>> elements = new ArrayList<>();

	private @Nullable RunFill run;

	private CalculatedValues(NodeFields fields, @Nullable String earlier) {
		this.fields = fields;
		this.earlier = earlier == null ? null : (Map<?, ?>) RunJson.valueOfAnOwnText(earlier);
	}

	/// `null` for a node without `retry` and without `split`.
	static @Nullable CalculatedValues of(PreparedNode node, Supplier<@Nullable String> earlier) {
		return switch (node) {
			// It has no value to calculate.
			case PreparedRequestNode _ -> null;
			case OpenRequestNode open ->
				open.retry() == null && open.split() == null ? null : new CalculatedValues(open.fields(), earlier.get());
			case PreparedOperationNode operation -> operation.retry() == null && operation.split() == null ? null
					: new CalculatedValues(operation.fields(), earlier.get());
		};
	}

	/// Before the first calculation of the fill.
	void giveTo(RunFill fill) {
		run = fill;
		if (earlier != null) {
			List<OpenValue> values = fields.openValues();
			((Map<?, ?>) earlier.get(VALUES))
				.forEach((number, form) -> fill.give(values.get(Integer.parseInt((String) number)), valueOf(form)));
		}
	}

	/// The list from `description`, when an earlier process calculated the values of its elements.
	Optional<List<?>> elementsOf(Object description) {
		if (earlier == null || !(earlier.get(ELEMENTS) instanceof List<?> saved)) {
			return Optional.empty();
		}
		Map<OpenValue, Integer> numbers = numbersIn(description);
		return Optional.of(saved.stream()
			.map(element -> JsonCopy.of(description,
					part -> part instanceof OpenValue open ? valueOf(((List<?>) element).get(numbers.get(open))) : part))
			.toList());
	}

	/// The values that the next element of the list got for the open values of `description`.
	void element(Object description, Map<OpenValue, Object> values) {
		elements.add(OpenValue.allIn(description).stream().map(open -> formOf(values.get(open))).toList());
	}

	/// After the fill; empty for a fill with the values of an earlier process, which the run has saved already.
	Optional<String> newText() {
		if (earlier != null || run == null) {
			return Optional.empty();
		}
		Map<String, Object> values = new LinkedHashMap<>();
		run.givenOf(fields.openValues()).forEach((number, value) -> values.put(number.toString(), formOf(value)));
		Map<String, Object> text = new LinkedHashMap<>();
		text.put(VALUES, values);
		if (!elements.isEmpty()) {
			text.put(ELEMENTS, elements);
		}
		return Optional.of(RunJson.textOf(text)
			.orElseThrow(() -> new IllegalStateException("The calculated values have too many levels.")));
	}

	private static Map<OpenValue, Integer> numbersIn(Object description) {
		Map<OpenValue, Integer> numbers = new IdentityHashMap<>();
		for (OpenValue open : OpenValue.allIn(description)) {
			numbers.put(open, numbers.size());
		}
		return numbers;
	}

	/// Each list in the result is a value with its kind, so that none looks like one of the run.
	private static Object formOf(Object value) {
		return switch (value) {
			case RunValue(Object json) -> Arrays.asList(OF_THE_RUN, json);
			case RunText(List<RunText.Part> parts) -> formOfTheText(parts);
			case null, default -> value;
		};
	}

	/// With the full text in 1 piece, and then the kind and the length of each part.
	private static List<Object> formOfTheText(List<RunText.Part> parts) {
		StringBuilder text = new StringBuilder();
		List<Object> lengths = new ArrayList<>(2 * parts.size());
		for (RunText.Part part : parts) {
			text.append(part.text());
			lengths.add(part instanceof RunText.Part.OfTheNode ? TEXT_OF_THE_NODE : TEXT_OF_THE_RUN);
			lengths.add(part.text().length());
		}
		List<Object> form = new ArrayList<>(List.of(TEXT, text.toString()));
		form.addAll(lengths);
		return form;
	}

	private static Object valueOf(Object form) {
		if (!(form instanceof List<?> saved)) {
			return form;
		}
		if (OF_THE_RUN.equals(saved.getFirst())) {
			return new RunValue(saved.get(1));
		}
		String text = (String) saved.get(1);
		List<RunText.Part> parts = new ArrayList<>();
		int start = 0;
		for (int i = 2; i < saved.size(); i += 2) {
			int end = start + ((Number) saved.get(i + 1)).intValue();
			String part = text.substring(start, end);
			parts.add(TEXT_OF_THE_NODE.equals(saved.get(i)) ? new RunText.Part.OfTheNode(part)
					: new RunText.Part.OfTheRun(part));
			start = end;
		}
		return new RunText(parts);
	}

}
