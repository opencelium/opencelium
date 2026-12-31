package io.opencelium.core.connector.shared;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.common.connector.ConnectorLimits;
import io.opencelium.common.connector.ConnectorLimits.Pace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class FieldRulesTest {

	private final List<FieldError> errors = new ArrayList<>();

	@ParameterizedTest(name = "{0}")
	@MethodSource("correctLimits")
	void limitsGivesTheLimitsAndNoErrorWhenEachNumberIsCorrect(String form, Map<String, Object> value,
			ConnectorLimits expected) {
		ConnectorLimits limits = FieldRules.limits(value, errors);

		assertThat(errors).as("the errors").isEmpty();
		assertThat(limits).as("the limits").isEqualTo(expected);
	}

	static Stream<Arguments> correctLimits() {
		return Stream.of(
				arguments("the smallest numbers",
						Map.of("maxParallelRequests", 1, "pace", Map.of("requests", 1, "seconds", 1)),
						new ConnectorLimits(1, new Pace(1, 1))),
				arguments("the largest numbers",
						Map.of("maxParallelRequests", 100, "pace", Map.of("requests", 10_000, "seconds", 3_600)),
						new ConnectorLimits(100, new Pace(10_000, 3_600))),
				arguments("only the parallel requests", Map.of("maxParallelRequests", 5),
						new ConnectorLimits(5, null)),
				arguments("only the pace", Map.of("pace", Map.of("requests", 60, "seconds", 30)),
						new ConnectorLimits(null, new Pace(60, 30))),
				arguments("a pace that is null", limits(5, null), new ConnectorLimits(5, null)),
				arguments("parallel requests that are null", limits(null, Map.of("requests", 60, "seconds", 30)),
						new ConnectorLimits(null, new Pace(60, 30))));
	}

	@Test
	void limitsGivesNoLimitsAndNoErrorWhenTheValueIsNull() {
		ConnectorLimits limits = FieldRules.limits(null, errors);

		assertThat(errors).as("the errors").isEmpty();
		assertThat(limits).as("the limits").isNull();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("ruleBreaks")
	void limitsNamesTheFieldAndGivesNoLimitsWhenAFieldBreaksARule(String form, Object value, String field,
			FieldProblem problem) {
		ConnectorLimits limits = FieldRules.limits(value, errors);

		assertThat(errors).as("the errors").containsExactly(new FieldError(field, problem));
		assertThat(limits).as("the limits").isNull();
	}

	static Stream<Arguments> ruleBreaks() {
		String parallelRequests = "limits.maxParallelRequests";
		String requests = "limits.pace.requests";
		String seconds = "limits.pace.seconds";
		return Stream.of(arguments("limits that are a number", 5, "limits", FieldProblem.WRONG_TYPE),
				arguments("limits that are a list", List.of(5), "limits", FieldProblem.WRONG_TYPE),
				arguments("empty limits", Map.of(), "limits", FieldProblem.MISSING_FIELD),
				arguments("limits with null in each field", limits(null, null), "limits", FieldProblem.MISSING_FIELD),
				arguments("an unknown field", Map.of("maxParallelRequests", 5, "maxRequests", 5),
						"limits.maxRequests", FieldProblem.UNKNOWN_FIELD),
				arguments("0 parallel requests", parallelRequests(0), parallelRequests, FieldProblem.OUTSIDE_LIMITS),
				arguments("101 parallel requests", parallelRequests(101), parallelRequests,
						FieldProblem.OUTSIDE_LIMITS),
				arguments("parallel requests above the largest long", parallelRequests(BigInteger.TWO.pow(70)),
						parallelRequests, FieldProblem.OUTSIDE_LIMITS),
				arguments("parallel requests with a fraction", parallelRequests(1.5), parallelRequests,
						FieldProblem.WRONG_TYPE),
				arguments("parallel requests that are a text", parallelRequests("5"), parallelRequests,
						FieldProblem.WRONG_TYPE),
				arguments("parallel requests that are a boolean", parallelRequests(true), parallelRequests,
						FieldProblem.WRONG_TYPE),
				arguments("a pace that is a number", Map.of("pace", 60), "limits.pace", FieldProblem.WRONG_TYPE),
				arguments("a pace without seconds", Map.of("pace", Map.of("requests", 60)), seconds,
						FieldProblem.MISSING_FIELD),
				arguments("a pace with null seconds", pace(60, null), seconds, FieldProblem.MISSING_FIELD),
				arguments("a pace without requests", Map.of("pace", Map.of("seconds", 60)), requests,
						FieldProblem.MISSING_FIELD),
				arguments("an unknown field in the pace",
						Map.of("pace", Map.of("requests", 60, "seconds", 60, "minutes", 1)), "limits.pace.minutes",
						FieldProblem.UNKNOWN_FIELD),
				arguments("a pace of 0 requests", pace(0, 60), requests, FieldProblem.OUTSIDE_LIMITS),
				arguments("a pace of 10,001 requests", pace(10_001, 60), requests, FieldProblem.OUTSIDE_LIMITS),
				arguments("a pace with requests that are a text", pace("60", 60), requests, FieldProblem.WRONG_TYPE),
				arguments("a pace of 0 seconds", pace(60, 0), seconds, FieldProblem.OUTSIDE_LIMITS),
				arguments("a pace of 3,601 seconds", pace(60, 3_601), seconds, FieldProblem.OUTSIDE_LIMITS),
				arguments("a pace with a fraction of a second", pace(60, 0.5), seconds, FieldProblem.WRONG_TYPE));
	}

	@Test
	void limitsNamesEachFieldWhenSeveralFieldsBreakARule() {
		Map<String, Object> value = Map.of("maxParallelRequests", 101, "pace", Map.of("requests", 0));

		ConnectorLimits limits = FieldRules.limits(value, errors);

		assertThat(errors).as("the errors")
			.containsExactlyInAnyOrder(new FieldError("limits.maxParallelRequests", FieldProblem.OUTSIDE_LIMITS),
					new FieldError("limits.pace.requests", FieldProblem.OUTSIDE_LIMITS),
					new FieldError("limits.pace.seconds", FieldProblem.MISSING_FIELD));
		assertThat(limits).as("the limits").isNull();
	}

	private static Map<String, Object> limits(Object maxParallelRequests, Object pace) {
		Map<String, Object> limits = new HashMap<>();
		limits.put("maxParallelRequests", maxParallelRequests);
		limits.put("pace", pace);
		return limits;
	}

	private static Map<String, Object> parallelRequests(Object number) {
		return Map.of("maxParallelRequests", number);
	}

	private static Map<String, Object> pace(Object requests, Object seconds) {
		Map<String, Object> pace = new HashMap<>();
		pace.put("requests", requests);
		pace.put("seconds", seconds);
		return Map.of("pace", pace);
	}

}
