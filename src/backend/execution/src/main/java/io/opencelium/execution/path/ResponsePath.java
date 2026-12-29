package io.opencelium.execution.path;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import io.opencelium.common.invoker.ErrorCondition;
import io.opencelium.common.invoker.Response;
import io.opencelium.execution.path.ReadableResponse.Existence;

public final class ResponsePath {

	/** The memory limit of a path ends with its evaluation, but the texts stay: many paths could fill the memory. */
	public static final int MAX_VALUE_CHARACTERS = 10_485_760;

	private static final String DEFAULT_STATUS = "default";

	private ResponsePath() {
	}

	static List<String> values(InvokerPath path, ReceivedResponse response) {
		return new ReadableResponse(response, guardWithoutTimeLimit()).values(path);
	}

	static boolean errorConditionApplies(List<Response> responses, ReceivedResponse response) {
		List<ErrorCondition> conditions = conditionsOf(responses, response.statusCode());
		return !conditions.isEmpty() && anyApplies(conditions, response, guardWithoutTimeLimit());
	}

	static boolean anyApplies(List<ErrorCondition> conditions, ReceivedResponse response, EvaluationGuard guard) {
		return anyApplies(conditions, new ReadableResponse(response, guard));
	}

	static ConditionsResult conditionsInARun(List<Response> responses, int statusCode, ReadableResponse response) {
		try {
			if (anyApplies(conditionsOf(responses, statusCode), response)) {
				return new ConditionsResult.Applies(errorConditionPaths(responses, statusCode));
			}
		}
		catch (PathTimeLimitException | PathMemoryLimitException limitEnded) {
			return new ConditionsResult.AboveLimit();
		}
		return response.isAboveALimit() ? new ConditionsResult.AboveLimit() : new ConditionsResult.DoesNotApply();
	}

	private static boolean anyApplies(List<ErrorCondition> conditions, ReadableResponse response) {
		return conditions.stream().anyMatch(condition -> applies(condition, response));
	}

	static Optional<Map<InvokerPath, String>> valueTexts(List<InvokerPath> paths, ReceivedResponse response,
			EvaluationGuard guard) {
		return valueTexts(paths, List.of(), response, guard);
	}

	static Optional<Map<InvokerPath, String>> valueTexts(List<InvokerPath> paths, List<InvokerPath> optionalPaths,
			ReceivedResponse response, EvaluationGuard guard) {
		return valueTexts(paths, optionalPaths, response, MAX_VALUE_CHARACTERS, guard);
	}

	static Optional<Map<InvokerPath, String>> valueTexts(List<InvokerPath> paths, List<InvokerPath> optionalPaths,
			ReceivedResponse response, long maxCharacters, EvaluationGuard guard) {
		ReadableResponse readable = new ReadableResponse(response, guard);
		Map<InvokerPath, String> texts = new LinkedHashMap<>();
		long characters = 0;
		for (InvokerPath path : paths) {
			if (texts.containsKey(path)) {
				continue;
			}
			Optional<String> text = readable.firstScalarText(path);
			if (text.isEmpty() || text.get().length() > maxCharacters - characters) {
				return Optional.empty();
			}
			texts.put(path, text.get());
			characters += text.get().length();
		}
		for (InvokerPath path : optionalPaths) {
			if (texts.containsKey(path)) {
				continue;
			}
			Optional<String> text = readable.firstScalarText(path);
			if (text.isPresent() && text.get().length() <= maxCharacters - characters) {
				texts.put(path, text.get());
				characters += text.get().length();
			}
		}
		return Optional.of(texts);
	}

	private static EvaluationGuard guardWithoutTimeLimit() {
		return new EvaluationGuard(TimeLimit.none(), EvaluationThreads.memoryOfCurrentThread());
	}

	public static boolean needsBody(List<Response> responses, int statusCode) {
		return conditionsOf(responses, statusCode).stream().anyMatch(ResponsePath::readsBody);
	}

	public static List<String> errorConditionPaths(List<Response> responses, int statusCode) {
		return conditionsOf(responses, statusCode).stream()
			.map(ErrorCondition::path)
			.filter(Objects::nonNull)
			.distinct()
			.toList();
	}

	static List<ErrorCondition> conditionsOf(List<Response> responses, int statusCode) {
		Optional<Response> applying = responseWithStatus(responses, String.valueOf(statusCode))
			.or(() -> responseWithStatus(responses, statusCode / 100 + "XX"))
			.or(() -> responseWithStatus(responses, DEFAULT_STATUS));
		// The list is null for a response without an error condition, and map() then gives an empty Optional.
		return applying.map(Response::errorIfs).orElse(List.of());
	}

	private static Optional<Response> responseWithStatus(List<Response> responses, String status) {
		return responses.stream().filter(response -> status.equals(response.status())).findFirst();
	}

	private static boolean readsBody(ErrorCondition condition) {
		if (condition.path() == null) {
			return condition.contains() != null;
		}
		return pathOf(condition).filter(path -> path.source() == PathSource.BODY).isPresent();
	}

	private static boolean applies(ErrorCondition condition, ReadableResponse response) {
		response.checkTimeLimit();
		if (condition.path() == null) {
			return condition.contains() != null && response.bodyText().contains(condition.contains());
		}
		Optional<InvokerPath> found = pathOf(condition);
		if (found.isEmpty()) {
			return false;
		}
		InvokerPath path = found.get();
		if (condition.exists() != null) {
			return response.existence(path) == (condition.exists() ? Existence.FOUND : Existence.ABSENT);
		}
		if (condition.equals() != null) {
			return response.anyValue(path, condition.equals()::equals);
		}
		return condition.contains() != null && response.anyValue(path, value -> value.contains(condition.contains()));
	}

	private static Optional<InvokerPath> pathOf(ErrorCondition condition) {
		try {
			return Optional.of(InvokerPath.parse(condition.path()));
		}
		catch (IllegalArgumentException outsideTheDialect) {
			return Optional.empty();
		}
	}

}
