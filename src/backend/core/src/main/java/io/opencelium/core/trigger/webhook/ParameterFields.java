package io.opencelium.core.trigger.webhook;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.tenant.json.StoredJson;
import io.opencelium.core.trigger.shared.FieldError;
import io.opencelium.core.trigger.shared.FieldProblem;
import io.opencelium.core.trigger.shared.FieldRules;
import io.opencelium.execution.path.InvokerPath;
import io.opencelium.execution.path.PathSource;

/// `parameters` has only the correct entries when `errors` is not empty.
record ParameterFields(List<ExpectedParameter> parameters, List<FieldError> errors) {

	static final String PARAMETERS = "parameters";

	static final int MAX_PARAMETERS = 100;

	private static final String IN = "in";

	private static final String PATH = "path";

	private static final String TYPE = "type";

	private static final String REQUIRED = "required";

	private static final Set<String> FIELDS = Set.of(IN, PATH, TYPE, REQUIRED);

	private static final Set<ParameterType> TYPES_IN_THE_QUERY = Set.of(ParameterType.TEXT, ParameterType.NUMBER,
			ParameterType.BOOLEAN);

	ParameterFields {
		parameters = List.copyOf(parameters);
		errors = List.copyOf(errors);
	}

	static ParameterFields examine(@Nullable Object parameters) {
		if (parameters == null) {
			return new ParameterFields(List.of(), List.of());
		}
		if (!(parameters instanceof List<?> entries)) {
			return refusal(FieldProblem.WRONG_TYPE);
		}
		if (entries.size() > MAX_PARAMETERS) {
			return refusal(FieldProblem.WRONG_FORM);
		}
		List<ExpectedParameter> correct = new ArrayList<>();
		List<FieldError> errors = new ArrayList<>();
		for (int i = 0; i < entries.size(); i++) {
			String name = PARAMETERS + "[" + i + "]";
			if (entries.get(i) instanceof Map<?, ?> entry) {
				List<FieldError> ofTheEntry = new ArrayList<>();
				examineEntry(entry, ofTheEntry).ifPresent(correct::add);
				ofTheEntry.forEach(error -> errors.add(new FieldError(name + "." + error.field(), error.problem())));
			}
			else {
				errors.add(new FieldError(name, FieldProblem.WRONG_TYPE));
			}
		}
		return new ParameterFields(correct, errors);
	}

	private static ParameterFields refusal(FieldProblem problem) {
		return new ParameterFields(List.of(), List.of(new FieldError(PARAMETERS, problem)));
	}

	private static Optional<ExpectedParameter> examineEntry(Map<?, ?> entry, List<FieldError> errors) {
		Map<String, @Nullable Object> fields = new LinkedHashMap<>();
		entry.forEach((field, value) -> fields.put((String) field, value));
		ParameterPlace in = oneOf(ParameterPlace::of, IN, fields, errors);
		String path = FieldRules.text(PATH, fields, errors);
		if (path != null && !isPathIn(in, path)) {
			errors.add(new FieldError(PATH, FieldProblem.WRONG_FORM));
		}
		ParameterType type = oneOf(ParameterType::of, TYPE, fields, errors);
		if (in == ParameterPlace.QUERY && type != null && !TYPES_IN_THE_QUERY.contains(type)) {
			errors.add(new FieldError(TYPE, FieldProblem.WRONG_FORM));
		}
		boolean required = FieldRules.truthValue(REQUIRED, false, fields, errors);
		FieldRules.refuseOthers(FIELDS, fields, errors);
		return errors.isEmpty() ? Optional.of(new ExpectedParameter(in, path, type, required)) : Optional.empty();
	}

	private static <T> @Nullable T oneOf(Function<String, Optional<T>> values, String field,
			Map<String, @Nullable Object> fields, List<FieldError> errors) {
		String text = FieldRules.text(field, fields, errors);
		if (text == null) {
			return null;
		}
		Optional<T> value = values.apply(text);
		if (value.isEmpty()) {
			errors.add(new FieldError(field, FieldProblem.WRONG_FORM));
		}
		return value.orElse(null);
	}

	private static boolean isPathIn(@Nullable ParameterPlace in, String text) {
		if (!StoredJson.keepsText(text)) {
			return false;
		}
		try {
			InvokerPath path = new InvokerPath(PathSource.BODY, text);
			return in == ParameterPlace.QUERY ? path.onlyName().isPresent() : path.isDefinite();
		}
		catch (IllegalArgumentException outsideTheDialect) {
			return false;
		}
	}

}
