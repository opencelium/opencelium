package io.opencelium.core.connector.shared;

import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The name, the description and the time limit of a connector as a value: the constructor examines the 3 fields with
 * the rules of the make, so an operation that takes the value never stores a name or a time limit that a make refuses.
 * The text of a refusal names the fields and no value, and the text of the value shows no name and no description.
 */
class ConnectorFieldsTest {

	@Test
	void constructorKeepsTheFieldsWhenEachFieldIsAtALimit() {
		ConnectorFields shortest = new ConnectorFields("s", null, 1, null);
		ConnectorFields longest = new ConnectorFields("n".repeat(100), "d".repeat(1_000), 300, null);

		assertThat(shortest.name()).isEqualTo("s");
		assertThat(shortest.description()).isNull();
		assertThat(shortest.timeoutSeconds()).isEqualTo(1);
		assertThat(longest.name()).hasSize(100);
		assertThat(longest.description()).hasSize(1_000);
		assertThat(longest.timeoutSeconds()).isEqualTo(300);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("ruleBreaks")
	void constructorThrowsAndNamesTheFieldWhenAFieldBreaksARule(String form, String name, String description,
			int timeoutSeconds, String field) {
		assertThatThrownBy(() -> new ConnectorFields(name, description, timeoutSeconds, null))
			.isExactlyInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining(field);
	}

	static Stream<Arguments> ruleBreaks() {
		return Stream.of(arguments("no name", null, null, 30, "name"), arguments("an empty name", "", null, 30, "name"),
				arguments("a name of 101 characters", "n".repeat(101), null, 30, "name"),
				arguments("a name with a control character", "Desk\nProd", null, 30, "name"),
				arguments("a description of 1,001 characters", "Desk", "d".repeat(1_001), 30, "description"),
				arguments("a time limit of 0 seconds", "Desk", null, 0, "timeoutSeconds"),
				arguments("a time limit of 301 seconds", "Desk", null, 301, "timeoutSeconds"));
	}

	@Test
	void constructorNamesNoValueInTheMessageWhenTheNameAndTheDescriptionBreakTheirRules() {
		String name = "Desk\n" + UUID.randomUUID();
		String description = UUID.randomUUID() + "d".repeat(1_000);

		assertThatThrownBy(() -> new ConnectorFields(name, description, 30, null)).isExactlyInstanceOf(
				IllegalArgumentException.class)
			.hasMessageContaining("name")
			.hasMessageContaining("description")
			.message()
			.doesNotContain(name)
			.doesNotContain(description);
	}

	@Test
	void toStringShowsNoNameAndNoDescription() {
		String name = "Desk " + UUID.randomUUID();
		String description = "The desk " + UUID.randomUUID();

		String text = new ConnectorFields(name, description, 45, null).toString();

		assertThat(text).doesNotContain(name).doesNotContain(description);
	}

}
