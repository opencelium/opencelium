package io.opencelium.core.connector.edit;

import java.math.BigInteger;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.common.connector.ConnectorLimits;
import io.opencelium.common.connector.ConnectorLimits.Pace;
import io.opencelium.core.connector.edit.FieldsChangeBody.Examined;
import io.opencelium.core.connector.shared.ConnectorProxy;
import io.opencelium.core.connector.shared.ConnectorView;
import io.opencelium.core.connector.shared.FieldError;
import io.opencelium.core.connector.shared.FieldProblem;
import io.opencelium.core.connector.shared.SessionState;
import io.opencelium.core.connector.shared.TestResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The body of a change of the fields of a connector: {@code name}, {@code description}, {@code timeoutSeconds} and
 * {@code limits}, with the rules of the body table of a make. The connector name has 1 to 100 characters and no control
 * character, the description has 1,000 characters or less, and the time limit is a whole number from 1 to 300; a
 * character is a Unicode code point. Only the fields of the body change: a field that the body does not name keeps its
 * value. A description or limits of {@code null} remove them, and a time limit of {@code null} gives the default of 30
 * seconds. Each other field, also {@code invoker}, {@code values} and {@code tlsCertificateCheck}, is an unknown field
 * of the change, also with {@code null}. The examination names each field that breaks a rule. The text of the body
 * shows no value, because Spring writes the text of a request body to the log and a value can be a credential.
 */
class FieldsChangeBodyTest {

	/** The connector before the change: each field has a value that no change of the tests gives. */
	private static final ConnectorView CURRENT = new ConnectorView("6f1c2a", "Desk Prod",
			"The desk of the production.", "invoker-1", 45, true, ConnectorProxy.INHERIT, null, "alice",
			Map.of("url", "https://desk.example.org", "apiKey", "****"), List.of(), List.of(), TestResult.NOT_TESTED,
			SessionState.NONE, 3);

	private static final ConnectorView CURRENT_WITH_LIMITS = new ConnectorView("6f1c2a", "Desk Prod",
			"The desk of the production.", "invoker-1", 45, true, ConnectorProxy.INHERIT,
			new ConnectorLimits(5, new Pace(60, 30)), "alice", Map.of("url", "https://desk.example.org"), List.of(),
			List.of(), TestResult.NOT_TESTED, SessionState.NONE, 3);

	@Test
	void examineGivesTheNewNameAndKeepsTheDescriptionAndTheTimeLimitWhenTheBodyHasOnlyTheName() {
		Examined examined = new FieldsChangeBody(Map.of("name", "Desk Test")).examine(CURRENT);

		assertThat(examined).as("the examined body")
			.isEqualTo(new Examined.Accepted("Desk Test", "The desk of the production.", 45, null));
	}

	@Test
	void examineGivesTheNewDescriptionAndKeepsTheNameAndTheTimeLimitWhenTheBodyHasOnlyTheDescription() {
		Examined examined = new FieldsChangeBody(Map.of("description", "The desk of the tests.")).examine(CURRENT);

		assertThat(examined).as("the examined body")
			.isEqualTo(new Examined.Accepted("Desk Prod", "The desk of the tests.", 45, null));
	}

	@Test
	void examineGivesTheNewTimeLimitAndKeepsTheNameAndTheDescriptionWhenTheBodyHasOnlyTheTimeLimit() {
		Examined examined = new FieldsChangeBody(Map.of("timeoutSeconds", 120)).examine(CURRENT);

		assertThat(examined).as("the examined body")
			.isEqualTo(new Examined.Accepted("Desk Prod", "The desk of the production.", 120, null));
	}

	@Test
	void examineGivesEachNewFieldWhenTheBodyHasTheNameTheDescriptionAndTheTimeLimit() {
		Examined examined = new FieldsChangeBody(
				Map.of("name", "Desk Test", "description", "The desk of the tests.", "timeoutSeconds", 120))
			.examine(CURRENT);

		assertThat(examined).as("the examined body")
			.isEqualTo(new Examined.Accepted("Desk Test", "The desk of the tests.", 120, null));
	}

	@Test
	void examineGivesNoDescriptionWhenTheBodyGivesNullForTheDescription() {
		Examined examined = new FieldsChangeBody(fields("description", null)).examine(CURRENT);

		assertThat(examined).as("the examined body").isEqualTo(new Examined.Accepted("Desk Prod", null, 45, null));
	}

	@Test
	void examineGivesTheTimeLimitOf30SecondsWhenTheBodyGivesNullForTheTimeLimit() {
		Examined examined = new FieldsChangeBody(fields("timeoutSeconds", null)).examine(CURRENT);

		assertThat(examined).as("the examined body")
			.isEqualTo(new Examined.Accepted("Desk Prod", "The desk of the production.", 30, null));
	}

	@Test
	void examineGivesTheNewLimitsInFullAndKeepsEachOtherFieldWhenTheBodyHasOnlyTheLimits() {
		Examined examined = new FieldsChangeBody(
				Map.of("limits", Map.of("pace", Map.of("requests", 10, "seconds", 1))))
			.examine(CURRENT_WITH_LIMITS);

		assertThat(examined).as("the examined body")
			.isEqualTo(new Examined.Accepted("Desk Prod", "The desk of the production.", 45,
					new ConnectorLimits(null, new Pace(10, 1))));
	}

	@Test
	void examineKeepsTheLimitsWhenTheBodyHasOnlyTheName() {
		Examined examined = new FieldsChangeBody(Map.of("name", "Desk Test")).examine(CURRENT_WITH_LIMITS);

		assertThat(examined).as("the examined body")
			.isEqualTo(new Examined.Accepted("Desk Test", "The desk of the production.", 45,
					new ConnectorLimits(5, new Pace(60, 30))));
	}

	@Test
	void examineGivesNoLimitsWhenTheBodyGivesNullForTheLimits() {
		Examined examined = new FieldsChangeBody(fields("limits", null)).examine(CURRENT_WITH_LIMITS);

		assertThat(examined).as("the examined body")
			.isEqualTo(new Examined.Accepted("Desk Prod", "The desk of the production.", 45, null));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("brokenLimits")
	void examineNamesTheFieldOfTheLimitsWhenTheLimitsBreakARule(String form, Map<String, Object> limits,
			FieldError error) {
		Examined examined = new FieldsChangeBody(Map.of("limits", limits)).examine(CURRENT_WITH_LIMITS);

		assertThat(examined).as("the examined body").isInstanceOfSatisfying(Examined.Refused.class,
				refused -> assertThat(refused.errors()).as("the errors").containsExactly(error));
	}

	static Stream<Arguments> brokenLimits() {
		return Stream.of(
				arguments("a pace without seconds", Map.of("pace", Map.of("requests", 60)),
						new FieldError("limits.pace.seconds", FieldProblem.MISSING_FIELD)),
				arguments("101 parallel requests", Map.of("maxParallelRequests", 101),
						new FieldError("limits.maxParallelRequests", FieldProblem.OUTSIDE_LIMITS)));
	}

	/**
	 * A name of 100 characters outside the Basic Multilingual Plane has 200 UTF-16 units, and it is still at the
	 * limit: the limit counts code points.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("limits")
	void examineGivesTheFieldsWhenEachFieldIsAtALimit(String form, String name, String description,
			int timeoutSeconds) {
		Examined examined = new FieldsChangeBody(
				Map.of("name", name, "description", description, "timeoutSeconds", timeoutSeconds))
			.examine(CURRENT);

		assertThat(examined).as("the examined body")
			.isEqualTo(new Examined.Accepted(name, description, timeoutSeconds, null));
	}

	static Stream<Arguments> limits() {
		return Stream.of(arguments("the shortest name and time limit", "s", "d", 1),
				arguments("the longest name, description and time limit", "n".repeat(100), "d".repeat(1_000), 300),
				arguments("a name of 100 code points outside the basic plane", "😀".repeat(100),
						"😀".repeat(1_000), 300));
	}

	/** A field of the make and a field of the read form are no fields of a change of the fields. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("otherFields")
	void examineGivesUnknownFieldWhenTheBodyHasAFieldOutsideTheChange(String form, String field, Object value) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("name", "Desk Test");
		body.put(field, value);

		Examined examined = new FieldsChangeBody(body).examine(CURRENT);

		assertThat(examined).as("the examined body").isInstanceOfSatisfying(Examined.Refused.class,
				refused -> assertThat(refused.errors()).as("the errors")
					.containsExactly(new FieldError(field, FieldProblem.UNKNOWN_FIELD)));
	}

	static Stream<Arguments> otherFields() {
		return Stream.of(arguments("an invoker key", "invoker", "invoker-2"),
				arguments("an invoker key that is null", "invoker", null),
				arguments("values", "values", Map.of("team", "red")),
				arguments("a TLS certificate check of false", "tlsCertificateCheck", false),
				arguments("a TLS certificate check that is null", "tlsCertificateCheck", null),
				arguments("a connector key", "key", "9b3e07"),
				arguments("an owner", "owner", "bob"),
				arguments("a misspelled field", "timeoutSecond", 30));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("ruleBreaks")
	void examineGivesTheProblemOfTheFieldWhenTheFieldBreaksARule(String form, String field, Object value,
			FieldProblem problem) {
		Examined examined = new FieldsChangeBody(fields(field, value)).examine(CURRENT);

		assertThat(examined).as("the examined body").isInstanceOfSatisfying(Examined.Refused.class,
				refused -> assertThat(refused.errors()).as("the errors")
					.containsExactly(new FieldError(field, problem)));
	}

	static Stream<Arguments> ruleBreaks() {
		return Stream.of(arguments("an empty name", "name", "", FieldProblem.OUTSIDE_LIMITS),
				arguments("a name of 101 characters", "name", "n".repeat(101), FieldProblem.OUTSIDE_LIMITS),
				arguments("a name with a line feed", "name", "Desk\nProd", FieldProblem.CONTROL_CHARACTER),
				arguments("a name with a C1 control character", "name", "Desk\u0085Prod",
						FieldProblem.CONTROL_CHARACTER),
				arguments("a name that is a number", "name", 42, FieldProblem.WRONG_TYPE),
				arguments("a name that is a boolean", "name", true, FieldProblem.WRONG_TYPE),
				arguments("a description of 1,001 characters", "description", "d".repeat(1_001),
						FieldProblem.OUTSIDE_LIMITS),
				arguments("a description that is a number", "description", 42, FieldProblem.WRONG_TYPE),
				arguments("a time limit of 0 seconds", "timeoutSeconds", 0, FieldProblem.OUTSIDE_LIMITS),
				arguments("a time limit of 301 seconds", "timeoutSeconds", 301, FieldProblem.OUTSIDE_LIMITS),
				arguments("a negative time limit", "timeoutSeconds", -30, FieldProblem.OUTSIDE_LIMITS),
				arguments("a time limit above the largest long", "timeoutSeconds",
						BigInteger.TWO.pow(70), FieldProblem.OUTSIDE_LIMITS),
				arguments("a time limit with a fraction", "timeoutSeconds", 1.5, FieldProblem.WRONG_TYPE),
				arguments("a time limit that is a text", "timeoutSeconds", "30", FieldProblem.WRONG_TYPE),
				arguments("a time limit that is a boolean", "timeoutSeconds", true, FieldProblem.WRONG_TYPE));
	}

	@Test
	void examineNamesEachFieldThatBreaksARuleWhenTheBodyBreaksSeveralRules() {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("name", "n".repeat(101));
		body.put("timeoutSeconds", 0);
		body.put("invoker", "invoker-2");

		Examined examined = new FieldsChangeBody(body).examine(CURRENT);

		assertThat(examined).as("the examined body").isInstanceOfSatisfying(Examined.Refused.class,
				refused -> assertThat(refused.errors()).as("the errors")
					.containsExactlyInAnyOrder(new FieldError("name", FieldProblem.OUTSIDE_LIMITS),
							new FieldError("timeoutSeconds", FieldProblem.OUTSIDE_LIMITS),
							new FieldError("invoker", FieldProblem.UNKNOWN_FIELD)));
	}

	/**
	 * A connector must have a name of 1 character or more, so a change cannot remove it. The change gives the same
	 * problem code as the make for a name that is {@code null}.
	 */
	@Test
	void examineGivesMissingFieldForTheNameWhenTheBodyGivesNullForTheName() {
		Examined examined = new FieldsChangeBody(fields("name", null)).examine(CURRENT);

		assertThat(examined).as("the examined body").isInstanceOfSatisfying(Examined.Refused.class,
				refused -> assertThat(refused.errors()).as("the errors")
					.containsExactly(new FieldError("name", FieldProblem.MISSING_FIELD)));
	}

	/**
	 * A log line or an exception can show the text of a body, and the body is not examined yet, so it does not know
	 * which value is a protected value: its text shows no value, also no value in a JSON object in the values and no
	 * value of a field outside the change.
	 */
	@Test
	void toStringShowsNoValueWhenTheBodyHasValues() {
		String name = "Desk " + uniqueValue();
		String description = uniqueValue();
		String publicValue = "https://desk-" + UUID.randomUUID() + ".example.org";
		String protectedValue = uniqueValue();
		String nestedValue = uniqueValue();
		String misplacedValue = uniqueValue();
		Map<String, Object> fields = new LinkedHashMap<>();
		fields.put("name", name);
		fields.put("description", description);
		fields.put("values",
				Map.of("url", publicValue, "apiKey", protectedValue, "team", Map.of("lead", nestedValue)));
		fields.put("apiKey", misplacedValue);

		String text = new FieldsChangeBody(fields).toString();

		assertThat(text).as("the text of the body").doesNotContain(name)
			.doesNotContain(description)
			.doesNotContain(publicValue)
			.doesNotContain(protectedValue)
			.doesNotContain(nestedValue)
			.doesNotContain(misplacedValue);
	}

	/** A body with 1 field; {@link Map#of} refuses a {@code null} value, and a JSON {@code null} is one. */
	private static Map<String, Object> fields(String field, Object value) {
		Map<String, Object> fields = new HashMap<>();
		fields.put(field, value);
		return fields;
	}

	/** A value that occurs in no other place; letters, digits and hyphens only. */
	private static String uniqueValue() {
		return "Key-" + UUID.randomUUID();
	}

}
