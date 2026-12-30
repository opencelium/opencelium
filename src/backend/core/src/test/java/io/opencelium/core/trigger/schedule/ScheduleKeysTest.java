package io.opencelium.core.trigger.schedule;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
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

class ScheduleKeysTest {

	@ParameterizedTest(name = "enabled: {0}")
	@ValueSource(booleans = { true, false })
	void examineSwitchGivesTheKeysAndEnabledWhenTheBodyIsCorrect(boolean enabled) {
		ScheduleKeys fields = ScheduleKeys
			.examineSwitch(Map.of("keys", List.of("7c20e1", "9b3e07"), "enabled", enabled));

		assertThat(fields).isEqualTo(new ScheduleKeys(List.of("7c20e1", "9b3e07"), enabled, List.of()));
	}

	@Test
	void examineDeleteGivesTheKeysWhenTheBodyIsCorrect() {
		ScheduleKeys fields = ScheduleKeys.examineDelete(Map.of("keys", List.of("7c20e1", "9b3e07")));

		assertThat(fields).isEqualTo(new ScheduleKeys(List.of("7c20e1", "9b3e07"), null, List.of()));
	}

	@Test
	void examineGivesEachKey1TimeWhenTheBodyNamesAKey2Times() {
		List<String> body = List.of("7c20e1", "9b3e07", "7c20e1");

		assertThat(ofASwitch(body).keys()).as("the switch").containsExactly("7c20e1", "9b3e07");
		assertThat(ofADelete(body).keys()).as("the delete").containsExactly("7c20e1", "9b3e07");
	}

	@ParameterizedTest(name = "{0} keys")
	@ValueSource(ints = { 1, 100 })
	void examineGivesTheKeysWhenTheBodyHas1To100(int count) {
		List<String> keys = keys(count);

		assertThat(ofASwitch(keys).errors()).as("the errors of the switch").isEmpty();
		assertThat(ofASwitch(keys).keys()).as("the switch").isEqualTo(keys);
		assertThat(ofADelete(keys).errors()).as("the errors of the delete").isEmpty();
		assertThat(ofADelete(keys).keys()).as("the delete").isEqualTo(keys);
	}

	@ParameterizedTest(name = "{0} keys")
	@ValueSource(ints = { 0, 101 })
	void examineNamesKeysWhenTheirNumberIsOutsideTheLimits(int count) {
		List<String> keys = keys(count);

		assertThat(ofASwitch(keys).errors()).as("the switch")
			.containsExactly(new FieldError("keys", FieldProblem.WRONG_FORM));
		assertThat(ofADelete(keys).errors()).as("the delete")
			.containsExactly(new FieldError("keys", FieldProblem.WRONG_FORM));
	}

	@Test
	void examineGivesTheKeysWhen101EntriesName100DifferentKeys() {
		List<String> keys = keys(100);
		List<String> entries = Stream.concat(keys.stream(), Stream.of("key-1")).toList();

		assertThat(ofASwitch(entries)).as("the switch").isEqualTo(new ScheduleKeys(keys, false, List.of()));
		assertThat(ofADelete(entries)).as("the delete").isEqualTo(new ScheduleKeys(keys, null, List.of()));
	}

	@Test
	void examineNamesKeysWhenItsValueIsNull() {
		Map<String, @Nullable Object> ofASwitch = new HashMap<>(Map.of("enabled", false));
		ofASwitch.put("keys", null);
		Map<String, @Nullable Object> ofADelete = new HashMap<>();
		ofADelete.put("keys", null);

		assertThat(ScheduleKeys.examineSwitch(ofASwitch).errors()).as("the switch")
			.containsExactly(new FieldError("keys", FieldProblem.MISSING_FIELD));
		assertThat(ScheduleKeys.examineDelete(ofADelete).errors()).as("the delete")
			.containsExactly(new FieldError("keys", FieldProblem.MISSING_FIELD));
	}

	@Test
	void examineNamesKeysWhenTheBodyDoesNotHaveIt() {
		ScheduleKeys ofTheSwitch = ScheduleKeys.examineSwitch(Map.of("enabled", false));
		ScheduleKeys ofTheDelete = ScheduleKeys.examineDelete(Map.of());

		assertThat(ofTheSwitch.errors()).as("the switch")
			.containsExactly(new FieldError("keys", FieldProblem.MISSING_FIELD));
		assertThat(ofTheDelete.errors()).as("the delete")
			.containsExactly(new FieldError("keys", FieldProblem.MISSING_FIELD));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("valuesThatAreNoListOfTexts")
	void examineNamesOnlyKeysWhenTheirValueIsNotAListOfTexts(Object keys) {
		assertThat(ofASwitch(keys).errors()).as("the switch")
			.containsExactly(new FieldError("keys", FieldProblem.WRONG_TYPE));
		assertThat(ofADelete(keys).errors()).as("the delete")
			.containsExactly(new FieldError("keys", FieldProblem.WRONG_TYPE));
	}

	static Stream<Object> valuesThatAreNoListOfTexts() {
		return Stream.of("7c20e1", Map.of("key", "7c20e1"), 42, List.of(42), List.of("7c20e1", 42),
				Arrays.asList("7c20e1", null), List.of(List.of("7c20e1")));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectValuesOfEnabled")
	void examineSwitchNamesEnabledWhenItIsMissingOrNotABoolean(@Nullable Object enabled, FieldProblem problem) {
		Map<String, @Nullable Object> body = new HashMap<>(Map.of("keys", List.of("7c20e1")));
		body.put("enabled", enabled);

		ScheduleKeys fields = ScheduleKeys.examineSwitch(body);

		assertThat(fields.errors()).containsExactly(new FieldError("enabled", problem));
		assertThat(fields.keys()).as("keys").containsExactly("7c20e1");
	}

	static Stream<Arguments> incorrectValuesOfEnabled() {
		return Stream.of(arguments(null, FieldProblem.MISSING_FIELD), arguments("no", FieldProblem.WRONG_TYPE),
				arguments(0, FieldProblem.WRONG_TYPE));
	}

	@Test
	void examineSwitchNamesEnabledWhenTheBodyDoesNotHaveIt() {
		ScheduleKeys fields = ScheduleKeys.examineSwitch(Map.of("keys", List.of("7c20e1")));

		assertThat(fields.errors()).containsExactly(new FieldError("enabled", FieldProblem.MISSING_FIELD));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "enabled", "colour", "Keys" })
	void examineDeleteNamesTheFieldWhenADeleteHasNoSuchField(String field) {
		ScheduleKeys fields = ScheduleKeys.examineDelete(Map.of("keys", List.of("7c20e1"), field, false));

		assertThat(fields.errors()).containsExactly(new FieldError(field, FieldProblem.UNKNOWN_FIELD));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "cron", "workflow", "colour" })
	void examineSwitchNamesTheFieldWhenASwitchHasNoSuchField(String field) {
		ScheduleKeys fields = ScheduleKeys
			.examineSwitch(Map.of("keys", List.of("7c20e1"), "enabled", false, field, "red"));

		assertThat(fields.errors()).containsExactly(new FieldError(field, FieldProblem.UNKNOWN_FIELD));
	}

	@Test
	void examineSwitchNamesEachIncorrectFieldWhenTheBodyHasMoreThan1() {
		ScheduleKeys fields = ScheduleKeys.examineSwitch(Map.of("keys", List.of(), "enabled", "no", "colour", "red"));

		assertThat(fields.errors()).extracting(FieldError::field)
			.containsExactlyInAnyOrder("keys", "enabled", "colour");
	}

	private static ScheduleKeys ofASwitch(Object keys) {
		return ScheduleKeys.examineSwitch(Map.of("keys", keys, "enabled", false));
	}

	private static ScheduleKeys ofADelete(Object keys) {
		return ScheduleKeys.examineDelete(Map.of("keys", keys));
	}

	private static List<String> keys(int count) {
		return IntStream.rangeClosed(1, count).mapToObj(number -> "key-" + number).toList();
	}

}
