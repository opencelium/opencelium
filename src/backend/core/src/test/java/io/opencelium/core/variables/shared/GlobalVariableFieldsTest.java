package io.opencelium.core.variables.shared;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The examined fields of a global variable: no instance holds a field that breaks its rule. The text of the refusal
 * names each such field, and neither it nor the text of the fields shows a value, because a log line can show both.
 */
class GlobalVariableFieldsTest {

	private static final String MARKER = "Marker7f3a";

	@Test
	void constructorKeepsTheFieldsWhenEachFieldObeysItsRule() {
		GlobalVariableFields fields = fieldsOf("defaultTeam", Map.of("team", "Support"), "A team.");

		assertThat(fields.name()).isEqualTo("defaultTeam");
		assertThat(fields.value()).isEqualTo(Map.of("team", "Support"));
		assertThat(fields.description()).isEqualTo("A team.");
	}

	@Test
	void constructorKeepsNullWhenTheValueAndTheDescriptionAreNull() {
		GlobalVariableFields fields = fieldsOf("defaultTeam", null, null);

		assertThat(fields.value()).isNull();
		assertThat(fields.description()).isNull();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("fieldsThatBreakARule")
	void constructorNamesTheFieldsAndNoValueWhenAFieldBreaksItsRule(String form, String name, Object value,
			String description, String message) {
		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> fieldsOf(name, value, description))
			.withMessage(message);
	}

	static Stream<Arguments> fieldsThatBreakARule() {
		String tooLong = MARKER + "d".repeat(1_000);
		return Stream.of(
				arguments("no name", null, MARKER, null, "A field of a global variable breaks its rule: name."),
				arguments("a name with a dot", MARKER + ".a", MARKER, null,
						"A field of a global variable breaks its rule: name."),
				arguments("a value with the character U+0000 in a key", "defaultTeam", Map.of(MARKER + "\u0000", 1),
						null, "A field of a global variable breaks its rule: value."),
				arguments("a description that is too long", "defaultTeam", MARKER, tooLong,
						"A field of a global variable breaks its rule: description."),
				arguments("each field", MARKER + ".a", List.of(MARKER, "x\uD83D"), tooLong,
						"A field of a global variable breaks its rule: name, value, description."));
	}

	@Test
	void toStringShowsNoFieldWhenTheFieldsHaveValues() {
		String text = fieldsOf("name" + MARKER, List.of(MARKER), MARKER).toString();

		assertThat(text).doesNotContain(MARKER);
	}

	/** The fields of a global variable without a workflow limit that is not secret. */
	private static GlobalVariableFields fieldsOf(String name, Object value, String description) {
		return new GlobalVariableFields(name, value, description, null, false, null);
	}

}
