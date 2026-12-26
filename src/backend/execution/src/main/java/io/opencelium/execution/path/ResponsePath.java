package io.opencelium.execution.path;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import io.opencelium.common.invoker.ErrorCondition;
import io.opencelium.common.invoker.Response;
import io.opencelium.execution.path.ReadableResponse.Existence;

/**
 * What a received response gives for the error conditions of the responses of an operation: the values that a path of
 * the invoker format finds in it, and the answer if an error condition applies.
 * <p>
 * A path {@code body.$} reads the body only when the header {@code Content-Type} names a JSON media type, the body has
 * 1 MB or less in UTF-8, and it is JSON of a limited nesting depth; for each other body it finds no value, and no
 * condition on it applies. A path {@code header.$} reads the headers with names that are not case-sensitive, and
 * {@code header.$.cookies} reads the cookies of the headers {@code Set-Cookie}. {@code header.$.link.next} reads the URL of
 * the link with the relation type {@code next} in the headers {@code Link}, and {@code header.$.link} their text.
 * <p>
 * Each evaluation of 1 path has a memory limit of 128 MB. At that limit it stops, and the path gives no result. The
 * public way to evaluate the conditions is {@link EvaluationThreads#errorConditionApplies}, and the public way to read
 * the values for a caller, for example the values of the step references of an authentication step, is
 * {@link EvaluationThreads#valueTexts}. Both run the evaluation on a platform thread of the pool, with the time limit
 * of the request. This class holds the rules, and the methods in this package that evaluate on the thread of the caller
 * are for a platform thread and for tests.
 */
public final class ResponsePath {

	/**
	 * The most characters that the texts of the value paths of 1 response have together, and also the most that the kept
	 * and the new values of 1 run of the authentication steps have together. The memory limit of a path ends with its
	 * evaluation, and the texts stay in the memory after it, so many paths could otherwise fill the memory.
	 */
	public static final int MAX_VALUE_CHARACTERS = 10_485_760;

	private static final String DEFAULT_STATUS = "default";

	private ResponsePath() {
	}

	/**
	 * Evaluates the path on the thread of the caller, with the real measure of the memory and no time limit. The JVM
	 * measures the memory of a platform thread only, so this method is for a platform thread and for tests; the
	 * evaluation in the engine runs through {@link EvaluationThreads}.
	 *
	 * @param path     the path
	 * @param response the received response
	 * @return the text of each value that the path finds, without the nulls, in the order that the path finds them;
	 *         empty when it finds none, also when the path gives no result: the evaluation failed, or it reached the
	 *         memory limit of 128 MB, or the memory cannot be measured. The value of a function is its result and not
	 *         its inputs.
	 */
	static List<String> values(InvokerPath path, ReceivedResponse response) {
		return new ReadableResponse(response, guardWithoutTimeLimit()).values(path);
	}

	/**
	 * Evaluates the error conditions on the thread of the caller, with the real measure of the memory and no time
	 * limit. The JVM measures the memory of a platform thread only, so this method is for a platform thread and for
	 * tests; the evaluation in the engine runs through {@link EvaluationThreads}, with a time limit.
	 * <p>
	 * The response of the operation that applies is the one with the exact status code, else the one with the range of
	 * its class, for example {@code 2XX}, else {@code default}. When the body is not a JSON body, no error condition
	 * with a path {@code body.$} applies, also not one with {@code exists="false"}; a path {@code header.$} and a
	 * {@code contains} without a path still apply.
	 * <p>
	 * A condition with a path examines the values that the path finds one by one, in the order that the path finds
	 * them, and it stops at the first value that decides it: {@code exists="true"} applies at the first value, and
	 * {@code exists="false"} applies when the path finds none. {@code equals} and {@code contains} apply at the first
	 * value that matches. The value of a function is its result and not its inputs. When the evaluation of the path
	 * fails, for example for a function that gets a value of another type, or when it reaches the memory limit of 128
	 * MB, or when the memory cannot be measured, the path gives no result, and the condition does not apply, also not
	 * with {@code exists="false"}.
	 *
	 * @param responses the responses of the operation, each with its error conditions
	 * @param response  the received response
	 * @return {@code true} when at least 1 error condition of the response of the operation that applies to the status
	 *         code applies; {@code false} when no response of the operation applies
	 */
	static boolean errorConditionApplies(List<Response> responses, ReceivedResponse response) {
		List<ErrorCondition> conditions = conditionsOf(responses, response.statusCode());
		return !conditions.isEmpty() && anyApplies(conditions, response, guardWithoutTimeLimit());
	}

	/**
	 * Evaluates the error conditions on the current thread. The thread must be the thread that the guard measures.
	 *
	 * @param conditions the error conditions of the response that applies to the status code
	 * @param response   the received response
	 * @param guard      the limits of the evaluation
	 * @return {@code true} when at least 1 error condition applies
	 * @throws PathTimeLimitException when the time limit of the guard ends
	 */
	static boolean anyApplies(List<ErrorCondition> conditions, ReceivedResponse response, EvaluationGuard guard) {
		return anyApplies(conditions, new ReadableResponse(response, guard));
	}

	/**
	 * Evaluates the error conditions of an operation in the limits of a run, on the current thread. The thread must be the
	 * thread that the guard measures. The conditions share 1 parse of the body.
	 *
	 * @param responses  the responses of the operation, each with its error conditions
	 * @param statusCode the status code of the received response
	 * @param response   the received response with the limits of the run, which other paths can read after the conditions
	 * @return a condition that applies counts more than another one that is above a limit
	 */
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

	/**
	 * Reads the text of each path on the current thread. The thread must be the thread that the guard measures. A path
	 * gives the text of the first value that it finds that is a text, a number, {@code true} or {@code false}, or the
	 * cookies of {@code header.$.cookies}; a number or a boolean gives its JSON text.
	 *
	 * @param paths    the paths of the invoker format; a path that is in the list more than once is read once
	 * @param response the received response
	 * @param guard    the limits of the evaluation
	 * @return the text of each path; empty when at least 1 path finds no such value, also when it finds an object, an
	 *         array or null, when its body is no JSON body that a path reads, and when its evaluation gives no result;
	 *         also empty when the texts have more than {@value #MAX_VALUE_CHARACTERS} characters together
	 * @throws PathTimeLimitException when the time limit of the guard ends
	 */
	static Optional<Map<InvokerPath, String>> valueTexts(List<InvokerPath> paths, ReceivedResponse response,
			EvaluationGuard guard) {
		return valueTexts(paths, List.of(), response, guard);
	}

	/**
	 * Reads the text of each path as {@link #valueTexts(List, ReceivedResponse, EvaluationGuard)} does, and also the
	 * text of each optional path. A path that finds no such value is an error for the first list and no error for the
	 * optional list: the optional path then has no text in the result, and the other texts stay. The same applies to an
	 * optional path whose text would give more than {@value #MAX_VALUE_CHARACTERS} characters together with the texts
	 * before it.
	 *
	 * @param paths         the paths that must find a value
	 * @param optionalPaths the paths whose text the caller uses when they find a value
	 * @param response      the received response
	 * @param guard         the limits of the evaluation
	 * @return the text of each path of the first list and of each optional path that finds a value; empty when a path of
	 *         the first list finds no value, and when the texts of the first list are above the limit
	 * @throws PathTimeLimitException when the time limit of the guard ends
	 */
	static Optional<Map<InvokerPath, String>> valueTexts(List<InvokerPath> paths, List<InvokerPath> optionalPaths,
			ReceivedResponse response, EvaluationGuard guard) {
		return valueTexts(paths, optionalPaths, response, MAX_VALUE_CHARACTERS, guard);
	}

	/**
	 * Reads the texts as {@link #valueTexts(List, List, ReceivedResponse, EvaluationGuard)} does, with another limit of
	 * their characters.
	 *
	 * @param maxCharacters the most characters that the texts have together, in place of {@value #MAX_VALUE_CHARACTERS}
	 */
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

	/**
	 * Tells if the evaluation of the error conditions reads the body, so that a client keeps the body only when it
	 * must.
	 *
	 * @param responses  the responses of the operation, each with its error conditions
	 * @param statusCode the status code of the response
	 * @return {@code true} when the response of the operation that applies to the status code has an error condition
	 *         with a path {@code body.$} or a {@code contains} without a path; {@code false} for an error condition
	 *         with a path {@code header.$} alone, for a path outside the dialect, and when no response applies
	 */
	public static boolean needsBody(List<Response> responses, int statusCode) {
		return conditionsOf(responses, statusCode).stream().anyMatch(ResponsePath::readsBody);
	}

	/**
	 * Gives the paths of the error conditions that a message about an error can name.
	 *
	 * @param responses  the responses of the operation, each with its error conditions
	 * @param statusCode the status code of the response
	 * @return the path of each error condition of the response that applies to the status code, each path 1 time, in the
	 *         order of the conditions, as the invoker gives it; a condition without a path has none; empty when no
	 *         response applies
	 */
	public static List<String> errorConditionPaths(List<Response> responses, int statusCode) {
		return conditionsOf(responses, statusCode).stream()
			.map(ErrorCondition::path)
			.filter(Objects::nonNull)
			.distinct()
			.toList();
	}

	/** The error conditions of the response that applies to the status code; empty when none applies. */
	static List<ErrorCondition> conditionsOf(List<Response> responses, int statusCode) {
		Optional<Response> applying = responseWithStatus(responses, String.valueOf(statusCode))
			.or(() -> responseWithStatus(responses, statusCode / 100 + "XX"))
			.or(() -> responseWithStatus(responses, DEFAULT_STATUS));
		// The list of error conditions is null for a response without one.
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

	/** The path of the condition; empty for a path outside the dialect. */
	private static Optional<InvokerPath> pathOf(ErrorCondition condition) {
		try {
			return Optional.of(InvokerPath.parse(condition.path()));
		}
		catch (IllegalArgumentException outsideTheDialect) {
			return Optional.empty();
		}
	}

}
