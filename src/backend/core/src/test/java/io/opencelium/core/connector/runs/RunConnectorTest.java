package io.opencelium.core.connector.runs;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The limit of the item names that a run gets for a connector with missing values. The names keep their order, and the
 * first name that does not fit ends the list, also when a later name is short.
 */
class RunConnectorTest {

	@ParameterizedTest(name = "{0}")
	@MethodSource("limits")
	void cutToKeepsTheFirstNamesThatFitWhenTheNamesHaveALimit(String description, int maxCharacters,
			List<String> expected) {
		RunConnector.ValuesMissing connector = new RunConnector.ValuesMissing(List.of("url", "apiKey", "id"));

		assertThat(connector.cutTo(maxCharacters).missing()).as(description).isEqualTo(expected);
	}

	static Stream<Arguments> limits() {
		return Stream.of(arguments("all names fit exactly", 11, List.of("url", "apiKey", "id")),
				arguments("the last name does not fit", 10, List.of("url", "apiKey")),
				arguments("the second name does not fit, and the third one would", 8, List.of("url")),
				arguments("the first name is longer than the limit", 2, List.of()),
				arguments("no space for a name", 0, List.of()));
	}

}
