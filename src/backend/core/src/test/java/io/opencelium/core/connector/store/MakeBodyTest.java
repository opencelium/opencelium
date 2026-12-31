package io.opencelium.core.connector.store;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.common.connector.ConnectorLimits;
import io.opencelium.common.connector.ConnectorLimits.Pace;
import io.opencelium.core.connector.shared.FieldError;
import io.opencelium.core.connector.shared.FieldProblem;
import io.opencelium.core.connector.store.BodyTable.Examined;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class MakeBodyTest {

	@Test
	void examineGivesTheLimitsWhenTheBodyHasLimits() {
		Examined examined = BodyTable.examine(bodyWithLimits(
				Map.of("maxParallelRequests", 5, "pace", Map.of("requests", 60, "seconds", 30))));

		assertThat(examined.errors()).as("the errors").isEmpty();
		assertThat(examined.limits()).as("the limits").isEqualTo(new ConnectorLimits(5, new Pace(60, 30)));
	}

	@Test
	void examineGivesNoLimitsAndNoErrorWhenTheBodyGivesNullForTheLimits() {
		Examined examined = BodyTable.examine(bodyWithLimits(null));

		assertThat(examined.errors()).as("the errors").isEmpty();
		assertThat(examined.limits()).as("the limits").isNull();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("brokenLimits")
	void examineNamesTheFieldOfTheLimitsWhenTheLimitsBreakARule(String form, Map<String, Object> limits,
			FieldError error) {
		Examined examined = BodyTable.examine(bodyWithLimits(limits));

		assertThat(examined.errors()).as("the errors").containsExactly(error);
	}

	static Stream<Arguments> brokenLimits() {
		return Stream.of(
				arguments("a pace without seconds", Map.of("pace", Map.of("requests", 60)),
						new FieldError("limits.pace.seconds", FieldProblem.MISSING_FIELD)),
				arguments("101 parallel requests", Map.of("maxParallelRequests", 101),
						new FieldError("limits.maxParallelRequests", FieldProblem.OUTSIDE_LIMITS)));
	}

	/**
	 * A log line or an exception can show the text of a body, and the body is not examined yet, so it does not know
	 * which value is a protected value.
	 */
	@Test
	void toStringShowsNoValueWhenTheBodyHasValues() {
		String publicValue = "https://desk-" + UUID.randomUUID() + ".example.org";
		String protectedValue = uniqueValue();
		String nestedValue = uniqueValue();
		String misplacedValue = uniqueValue();
		Map<String, Object> fields = new LinkedHashMap<>();
		fields.put("name", "Desk Prod");
		fields.put("invoker", "invoker-1");
		fields.put("values",
				Map.of("url", publicValue, "apiKey", protectedValue, "team", Map.of("lead", nestedValue)));
		fields.put("apiKey", misplacedValue);

		String text = new MakeBody(fields).toString();

		assertThat(text).as("the text of the body").doesNotContain(publicValue)
			.doesNotContain(protectedValue)
			.doesNotContain(nestedValue)
			.doesNotContain(misplacedValue);
	}

	private static MakeBody bodyWithLimits(Map<String, Object> limits) {
		Map<String, Object> fields = new LinkedHashMap<>();
		fields.put("name", "Desk Prod");
		fields.put("invoker", "invoker-1");
		fields.put("limits", limits);
		return new MakeBody(fields);
	}

	/** A value that occurs in no other place; letters, digits and hyphens only. */
	private static String uniqueValue() {
		return "Key-" + UUID.randomUUID();
	}

}
