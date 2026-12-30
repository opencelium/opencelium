package io.opencelium.core.trigger.call;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;

import io.opencelium.common.transport.RunStartData;
import io.opencelium.core.dispatch.PathLimitsForTriggers;
import io.opencelium.core.trigger.shared.FieldError;
import io.opencelium.core.trigger.shared.FieldProblem;
import io.opencelium.core.trigger.webhook.ExpectedParameter;
import io.opencelium.core.trigger.webhook.ParameterPlace;
import io.opencelium.core.trigger.webhook.ParameterType;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.InvokerPath;
import io.opencelium.execution.path.JsonType;
import io.opencelium.execution.path.PathSource;
import io.opencelium.execution.path.ReceivedResponse;

@Service
class ParameterCheck {

	/// The number classes of Java also read texts that are no JSON, for example `+5`, `05` and digits that are not ASCII.
	private static final Pattern JSON_NUMBER = Pattern
		.compile("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?");

	private static final Set<String> JSON_BOOLEANS = Set.of("true", "false");

	private final EvaluationThreads evaluations;

	private final PathLimitsForTriggers limits;

	ParameterCheck(EvaluationThreads evaluations, PathLimitsForTriggers limits) {
		this.evaluations = evaluations;
		this.limits = limits;
	}

	List<FieldError> examine(List<ExpectedParameter> parameters, RunStartData startData) {
		List<FieldError> errors = new ArrayList<>();
		examineBody(in(ParameterPlace.BODY, parameters), startData, errors);
		in(ParameterPlace.QUERY, parameters)
			.forEach(parameter -> problemInTheQuery(parameter, startData.query())
				.ifPresent(problem -> errors.add(new FieldError(parameter.name(), problem))));
		return errors;
	}

	private static List<ExpectedParameter> in(ParameterPlace place, List<ExpectedParameter> parameters) {
		return parameters.stream().filter(parameter -> parameter.in() == place).toList();
	}

	/// All parameters in 1 evaluation, so that a large body becomes JSON only 1 time.
	private void examineBody(List<ExpectedParameter> parameters, RunStartData startData, List<FieldError> errors) {
		if (parameters.isEmpty()) {
			return;
		}
		Optional<List<JsonType>> found = evaluations.types(parameters.stream().map(ParameterCheck::pathOf).toList(),
				ReceivedResponse.withoutStatusCode(startData.headers(), startData.body()), limits.read());
		if (found.isEmpty()) {
			errors.add(new FieldError(ParameterPlace.BODY.text(), FieldProblem.WRONG_FORM));
			return;
		}
		Iterator<JsonType> types = found.get().iterator();
		parameters.forEach(parameter -> problemInTheBody(parameter, types.next())
			.ifPresent(problem -> errors.add(new FieldError(parameter.name(), problem))));
	}

	private static InvokerPath pathOf(ExpectedParameter parameter) {
		return new InvokerPath(PathSource.BODY, parameter.path());
	}

	private static Optional<FieldProblem> problemInTheBody(ExpectedParameter parameter, JsonType found) {
		return found == JsonType.NULL ? problemWithoutAValue(parameter)
				: problemUnless(found == jsonTypeOf(parameter.type()));
	}

	private static Optional<FieldProblem> problemInTheQuery(ExpectedParameter parameter,
			Map<String, List<String>> query) {
		List<String> values = pathOf(parameter).onlyName().map(query::get).orElse(List.of());
		return values.isEmpty() ? problemWithoutAValue(parameter)
				: problemUnless(values.size() == 1 && agrees(values.getFirst(), parameter.type()));
	}

	private static Optional<FieldProblem> problemWithoutAValue(ExpectedParameter parameter) {
		return parameter.required() ? Optional.of(FieldProblem.MISSING_FIELD) : Optional.empty();
	}

	private static Optional<FieldProblem> problemUnless(boolean correct) {
		return correct ? Optional.empty() : Optional.of(FieldProblem.WRONG_TYPE);
	}

	private static JsonType jsonTypeOf(ParameterType type) {
		return switch (type) {
			case TEXT -> JsonType.TEXT;
			case NUMBER -> JsonType.NUMBER;
			case BOOLEAN -> JsonType.BOOLEAN;
			case OBJECT -> JsonType.OBJECT;
			case ARRAY -> JsonType.ARRAY;
		};
	}

	private static boolean agrees(String text, ParameterType type) {
		return switch (type) {
			case TEXT -> true;
			case NUMBER -> JSON_NUMBER.matcher(text).matches();
			case BOOLEAN -> JSON_BOOLEANS.contains(text);
			case OBJECT, ARRAY -> false;
		};
	}

}
