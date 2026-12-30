package io.opencelium.core.trigger.schedule;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.core.trigger.shared.FieldError;
import io.opencelium.core.trigger.shared.FieldProblem;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class ScheduleFieldsTest {

	@ParameterizedTest(name = "enabled: {0}")
	@ValueSource(booleans = { true, false })
	void examineGivesEachFieldWhenTheBodyIsCorrect(boolean enabled) {
		ScheduleFields fields = ScheduleFields.examine(with("enabled", enabled));

		assertThat(fields).isEqualTo(new ScheduleFields("4d1e90", "Each night", "0 30 2 * * *", enabled, List.of()));
	}

	@Test
	void examineGivesEnabledWhenTheBodyHasNoFieldForIt() {
		ScheduleFields fields = ScheduleFields.examine(without("enabled"));

		assertThat(fields.errors()).as("errors").isEmpty();
		assertThat(fields.enabled()).as("enabled").isTrue();
	}

	/// A character outside the first 65,536 of Unicode has 2 `char` values in Java, and it counts 1 time.
	@ParameterizedTest(name = "{0} times {1}")
	@MethodSource("namesInTheLimits")
	void examineGivesTheNameWhenItHas1To100Characters(int times, String character) {
		String name = character.repeat(times);

		ScheduleFields fields = ScheduleFields.examine(with("name", name));

		assertThat(fields.errors()).as("errors").isEmpty();
		assertThat(fields.name()).as("name").isEqualTo(name);
	}

	static Stream<Arguments> namesInTheLimits() {
		return Stream.of(arguments(1, "n"), arguments(100, "n"), arguments(100, "\uD83C\uDF19"));
	}

	@ParameterizedTest(name = "{0} characters")
	@ValueSource(ints = { 0, 101 })
	void examineNamesTheNameWhenItsLengthIsOutsideTheLimits(int length) {
		ScheduleFields fields = ScheduleFields.examine(with("name", "n".repeat(length)));

		assertThat(fields.errors()).extracting(FieldError::field).containsExactly("name");
	}

	@ParameterizedTest(name = "code point {0}")
	@ValueSource(ints = { 0x00, 0x0A, 0x1F, 0x7F, 0x85 })
	void examineNamesTheNameWhenItHasAControlCharacter(int controlCharacter) {
		String name = "Each" + Character.toString(controlCharacter) + "night";

		ScheduleFields fields = ScheduleFields.examine(with("name", name));

		assertThat(fields.errors()).extracting(FieldError::field).containsExactly("name");
	}

	/// The database keeps another character in place of half a character, so a read would show another name.
	@Test
	void examineNamesTheNameWhenItHasHalfOfACharacter() {
		ScheduleFields fields = ScheduleFields.examine(with("name", "Each \uD83C night"));

		assertThat(fields.errors()).containsExactly(new FieldError("name", FieldProblem.WRONG_FORM));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "workflow", "name", "cron" })
	void examineNamesANecessaryFieldWhenTheBodyDoesNotHaveIt(String field) {
		ScheduleFields withoutTheField = ScheduleFields.examine(without(field));
		ScheduleFields withNull = ScheduleFields.examine(with(field, null));

		assertThat(withoutTheField.errors()).as("without the field")
			.containsExactly(new FieldError(field, FieldProblem.MISSING_FIELD));
		assertThat(withNull.errors()).as("with a JSON null")
			.containsExactly(new FieldError(field, FieldProblem.MISSING_FIELD));
	}

	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("valuesOfAWrongType")
	void examineNamesTheFieldWhenItsValueHasAWrongType(String field, Object value) {
		ScheduleFields fields = ScheduleFields.examine(with(field, value));

		assertThat(fields.errors()).containsExactly(new FieldError(field, FieldProblem.WRONG_TYPE));
	}

	static Stream<Arguments> valuesOfAWrongType() {
		return Stream.of(arguments("workflow", 5), arguments("name", true), arguments("cron", List.of("0 30 2 * * *")),
				arguments("enabled", "true"), arguments("enabled", 1));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "colour", "key", "timeZone", "nextRunAt", "Name" })
	void examineNamesTheFieldWhenAMakeHasNoSuchField(String field) {
		ScheduleFields fields = ScheduleFields.examine(with(field, "red"));

		assertThat(fields.errors()).containsExactly(new FieldError(field, FieldProblem.UNKNOWN_FIELD));
	}

	@Test
	void examineNamesEachIncorrectFieldWhenTheBodyHasMoreThan1() {
		Map<String, @Nullable Object> body = new HashMap<>();
		body.put("name", "");
		body.put("cron", 5);
		body.put("enabled", "no");
		body.put("colour", "red");

		ScheduleFields fields = ScheduleFields.examine(body);

		assertThat(fields.errors()).extracting(FieldError::field)
			.containsExactlyInAnyOrder("workflow", "name", "cron", "enabled", "colour");
	}

	private static Map<String, @Nullable Object> with(String field, @Nullable Object value) {
		Map<String, @Nullable Object> body = new HashMap<>(
				Map.of("workflow", "4d1e90", "name", "Each night", "cron", "0 30 2 * * *", "enabled", true));
		body.put(field, value);
		return body;
	}

	private static Map<String, @Nullable Object> without(String field) {
		Map<String, @Nullable Object> body = with(field, null);
		body.remove(field);
		return body;
	}

}
