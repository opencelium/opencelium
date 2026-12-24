package io.opencelium.core.workflow.rules;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.workflow.shared.WorkflowBody;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The rules of the field {@code settings} of a workflow. Each setting is optional. The examination names each unknown
 * and each incorrect field with its JSON Pointer in the body and its code, and without an alias, because a setting
 * belongs to no node. An incorrect setting hides no error of another part, and the errors of the nodes do not hide the
 * error of a setting. A JSON {@code null} is a value of another JSON type.
 * <p>
 * Each test gives the settings to a workflow that is correct in each other part, so that the workflow has exactly the
 * errors of the settings. The examination has the largest admin limits: 2,147,483,647 hours, which are 7,730,941,129,200
 * seconds, a permitted full log, and 2,147,483,647 full logs.
 */
class WorkflowSettingsRulesTest {

	@Test
	void examineGivesNoErrorWhenTheWorkflowHasEachSetting() {
		assertThat(errorsOf(WorkflowFixture.withEachSetting())).isEmpty();
	}

	/** The largest number of each setting is its largest admin limit. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{}", "{ \"timeZone\": \"UTC\" }", "{ \"maxDurationSeconds\": 1 }",
			"{ \"maxDurationSeconds\": 7730941129200 }", "{ \"secondStart\": \"parallel\" }",
			"{ \"secondStart\": \"wait\" }", "{ \"secondStart\": \"skip\" }",
			"{ \"fullLog\": {} }", "{ \"fullLog\": { \"enabled\": false } }",
			"{ \"fullLog\": { \"keepSuccessful\": 0 } }", "{ \"fullLog\": { \"keepSuccessful\": 2147483647 } }",
			"{ \"fullLog\": { \"keepFailed\": 0 } }", "{ \"fullLog\": { \"keepFailed\": 2147483647 } }" })
	void examineGivesNoErrorWhenTheSettingsHaveOnlySomeFieldsWithCorrectValues(String settings) {
		assertThat(errorsOfSettings(settings)).isEmpty();
	}

	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "+02:00", "GMT+02:00", "Z", "EST", "SystemV/PST8PDT", "europe/berlin", "Mars/Phobos", "" })
	void examineGivesInvalidValueWhenTheTimeZoneIsNoZoneName(String timeZone) {
		assertThat(errorsOfSettings("{ \"timeZone\": \"" + timeZone + "\" }"))
			.containsExactly(new Found(null, "/settings/timeZone", "invalid-value"));
	}

	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "queue", "SKIP", "skip ", "" })
	void examineGivesInvalidValueWhenTheSecondStartIsNotOneOfItsThreeValues(String secondStart) {
		assertThat(errorsOfSettings("{ \"secondStart\": \"" + secondStart + "\" }"))
			.containsExactly(new Found(null, "/settings/secondStart", "invalid-value"));
	}

	/**
	 * A reader that keeps only the lower bits of a number reads 1 for some of these values: with 32 bits for -4294967295,
	 * and with 64 bits for -18446744073709551615.
	 */
	@ParameterizedTest(name = "{1}")
	@CsvSource(delimiter = '|', textBlock = """
			maxDurationSeconds     | { "maxDurationSeconds": 0 }
			maxDurationSeconds     | { "maxDurationSeconds": -1 }
			maxDurationSeconds     | { "maxDurationSeconds": -4294967295 }
			maxDurationSeconds     | { "maxDurationSeconds": -18446744073709551615 }
			fullLog/keepSuccessful | { "fullLog": { "keepSuccessful": -1 } }
			fullLog/keepFailed     | { "fullLog": { "keepFailed": -1 } }
			""")
	void examineGivesOutsideLimitsWhenANumberIsBelowItsSmallestValue(String field, String settings) {
		assertThat(errorsOfSettings(settings))
			.containsExactly(new Found(null, "/settings/" + field, "outside-limits"));
	}

	/**
	 * Some of these numbers also need more bits than the number type of the setting: 64 bits for the longest run time, and
	 * 32 bits for the 2 numbers of full logs. A reader that keeps only the lower bits reads 1 for 4294967297 and for
	 * 18446744073709551617.
	 */
	@ParameterizedTest(name = "{1}")
	@CsvSource(delimiter = '|', textBlock = """
			maxDurationSeconds     | { "maxDurationSeconds": 7730941129201 }
			maxDurationSeconds     | { "maxDurationSeconds": 9223372036854775807 }
			maxDurationSeconds     | { "maxDurationSeconds": 9223372036854775808 }
			maxDurationSeconds     | { "maxDurationSeconds": 18446744073709551617 }
			fullLog/keepSuccessful | { "fullLog": { "keepSuccessful": 2147483648 } }
			fullLog/keepSuccessful | { "fullLog": { "keepSuccessful": 4294967297 } }
			fullLog/keepSuccessful | { "fullLog": { "keepSuccessful": 18446744073709551617 } }
			fullLog/keepFailed     | { "fullLog": { "keepFailed": 2147483648 } }
			fullLog/keepFailed     | { "fullLog": { "keepFailed": 4294967297 } }
			""")
	void examineGivesAboveAdminLimitWhenANumberIsAboveTheLargestAdminLimit(String field, String settings) {
		assertThat(errorsOfSettings(settings))
			.containsExactly(new Found(null, "/settings/" + field, "above-admin-limit"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "[]", "\"skip\"", "5", "true", "null" })
	void examineGivesWrongTypeWhenTheSettingsAreNoObject(String settings) {
		assertThat(errorsOfSettings(settings)).containsExactly(new Found(null, "/settings", "wrong-type"));
	}

	@ParameterizedTest(name = "{1}")
	@CsvSource(delimiter = '|', textBlock = """
			timeZone               | { "timeZone": 2 }
			timeZone               | { "timeZone": ["Europe/Berlin"] }
			maxDurationSeconds     | { "maxDurationSeconds": "600" }
			maxDurationSeconds     | { "maxDurationSeconds": true }
			secondStart            | { "secondStart": 1 }
			secondStart            | { "secondStart": { "schedule": "skip" } }
			fullLog                | { "fullLog": true }
			fullLog                | { "fullLog": [] }
			fullLog/enabled        | { "fullLog": { "enabled": "true" } }
			fullLog/enabled        | { "fullLog": { "enabled": 1 } }
			fullLog/keepSuccessful | { "fullLog": { "keepSuccessful": "2" } }
			fullLog/keepFailed     | { "fullLog": { "keepFailed": [3] } }
			""")
	void examineGivesWrongTypeWhenASettingHasAnotherJsonType(String field, String settings) {
		assertThat(errorsOfSettings(settings)).containsExactly(new Found(null, "/settings/" + field, "wrong-type"));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			timeZone               | { "timeZone": null }
			maxDurationSeconds     | { "maxDurationSeconds": null }
			secondStart            | { "secondStart": null }
			fullLog                | { "fullLog": null }
			fullLog/enabled        | { "fullLog": { "enabled": null } }
			fullLog/keepSuccessful | { "fullLog": { "keepSuccessful": null } }
			fullLog/keepFailed     | { "fullLog": { "keepFailed": null } }
			""")
	void examineGivesWrongTypeWhenASettingIsNull(String field, String settings) {
		assertThat(errorsOfSettings(settings)).containsExactly(new Found(null, "/settings/" + field, "wrong-type"));
	}

	@ParameterizedTest(name = "{1}")
	@CsvSource(delimiter = '|', textBlock = """
			maxDurationSeconds     | { "maxDurationSeconds": 1.5 }
			fullLog/keepSuccessful | { "fullLog": { "keepSuccessful": 1.5 } }
			fullLog/keepFailed     | { "fullLog": { "keepFailed": 1.5 } }
			""")
	void examineGivesWrongTypeWhenANumberIsNoWholeNumber(String field, String settings) {
		assertThat(errorsOfSettings(settings)).containsExactly(new Found(null, "/settings/" + field, "wrong-type"));
	}

	@ParameterizedTest(name = "{1}")
	@CsvSource(delimiter = '|', textBlock = """
			colour          | { "colour": "red" }
			timezone        | { "timezone": "Europe/Berlin" }
			enabled         | { "enabled": true }
			fullLog/colour  | { "fullLog": { "colour": "red" } }
			fullLog/Enabled | { "fullLog": { "Enabled": true } }
			""")
	void examineGivesUnknownFieldWhenTheSettingsOrTheFullLogHaveAnotherField(String field, String settings) {
		assertThat(errorsOfSettings(settings)).containsExactly(new Found(null, "/settings/" + field, "unknown-field"));
	}

	@Test
	void examineGivesEachErrorWhenTheSettingsAndTheNameAreIncorrect() {
		ObjectNode workflow = WorkflowFixture.withSettings("""
				{ "timeZone": "+02:00", "maxDurationSeconds": 0, "secondStart": "queue", "colour": "red",
				  "fullLog": { "enabled": "true", "keepFailed": -1 } }
				""").put("name", "");

		assertThat(errorsOf(workflow)).containsExactlyInAnyOrder(new Found(null, "/name", "outside-limits"),
				new Found(null, "/settings/timeZone", "invalid-value"),
				new Found(null, "/settings/maxDurationSeconds", "outside-limits"),
				new Found(null, "/settings/secondStart", "invalid-value"),
				new Found(null, "/settings/colour", "unknown-field"),
				new Found(null, "/settings/fullLog/enabled", "wrong-type"),
				new Found(null, "/settings/fullLog/keepFailed", "outside-limits"));
	}

	/** The result has 100 errors or less, and the node alone has 150. */
	@Test
	void examineGivesTheErrorOfTheSettingWhenTheNodesHaveMoreErrorsThanTheResultHasSpaceFor() {
		String unknownFields = IntStream.range(0, 150)
			.mapToObj(i -> ", \"x" + i + "\": 1")
			.collect(Collectors.joining());
		ObjectNode workflow = WorkflowFixture.withNode("parallel_1", "{ \"type\": \"parallel\"" + unknownFields + " }");
		workflow.putObject("settings").put("timeZone", "+02:00");

		assertThat(errorsOf(workflow)).hasSize(100)
			.contains(new Found(null, "/settings/timeZone", "invalid-value"));
	}

	/** The errors of a correct workflow with the settings. */
	private static List<Found> errorsOfSettings(String settings) {
		return errorsOf(WorkflowFixture.withSettings(settings));
	}

	private static List<Found> errorsOf(ObjectNode workflow) {
		WorkflowBody body = WorkflowBody.parse(workflow.toString().getBytes(UTF_8)).orElseThrow();
		return WorkflowRules.examine(body)
			.errors()
			.stream()
			.map(error -> new Found(error.alias(), error.path(), error.code().code()))
			.toList();
	}

	/** An error with the text of its code, as a response gives it. */
	private record Found(String alias, String path, String code) {

	}

}
