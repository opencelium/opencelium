package io.opencelium.core.workflow.rules;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.workflow.shared.AdminSettings;
import io.opencelium.core.workflow.shared.CheckResponse;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.core.workflow.shared.WorkflowSettings;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The choices of a workflow above an admin limit. A number is above its limit when it is larger; for the longest run
 * time, 1 hour of the limit is 3,600 seconds. A full log that is turned on is above its limit when an installation admin
 * does not permit it. A default above a limit gives nothing.
 * <p>
 * A new or changed choice above a limit is an error. A stored choice without a change is a warning, because an
 * installation admin can lower a limit after the save. The rules compare each choice alone with the stored one, also in
 * the full log. A read gives a warning for each stored choice above a limit.
 * <p>
 * Each finding has the code {@code above-admin-limit}, the JSON Pointer of the setting and no alias. Its message has the
 * setting key and the number of the limit, and no value of the workflow. For a full log that is not permitted, the
 * message has only the setting key.
 */
class AdminLimitRulesTest {

	private static final String CODE = "above-admin-limit";

	/** The admin limits of a new installation. */
	private static final AdminSettings DEFAULT_LIMITS = new AdminSettings(null, 24, true, 10);

	private static final AdminSettings LARGEST_LIMITS = new AdminSettings(null, 2_147_483_647, true, 2_147_483_647);

	/** Below the default of the longest run time and of the 2 numbers of full logs. */
	private static final AdminSettings LOWEST_LIMITS = new AdminSettings(null, 1, false, 1);

	/** The limits after an installation admin lowered them: 3,600 seconds, no full log and 5 full logs. */
	private static final AdminSettings LOWERED_LIMITS = new AdminSettings(null, 1, false, 5);

	/** Each choice is above {@link #LOWERED_LIMITS}. */
	private static final String EACH_CHOICE_ABOVE = """
			{ "maxDurationSeconds": 7200, "fullLog": { "enabled": true, "keepSuccessful": 8, "keepFailed": 9 } }
			""";

	@ParameterizedTest(name = "{1}")
	@MethodSource("choicesAtTheirLimits")
	void eachExaminationGivesNothingWhenEachChoiceIsAtItsLimit(AdminSettings limits, String settings) {
		ObjectNode workflow = WorkflowFixture.withSettings(settings);

		assertThat(eachExaminationOf(workflow, limits)).allSatisfy(AdminLimitRulesTest::assertNoFinding);
	}

	static Stream<Arguments> choicesAtTheirLimits() {
		return Stream.of(arguments(DEFAULT_LIMITS, """
				{ "maxDurationSeconds": 86400, "fullLog": { "enabled": true, "keepSuccessful": 10, "keepFailed": 10 } }
				"""), arguments(LARGEST_LIMITS, """
				{ "maxDurationSeconds": 7730941129200,
				  "fullLog": { "enabled": true, "keepSuccessful": 2147483647, "keepFailed": 2147483647 } }
				"""), arguments(LOWEST_LIMITS, """
				{ "maxDurationSeconds": 3600, "fullLog": { "enabled": false, "keepSuccessful": 1, "keepFailed": 1 } }
				"""));
	}

	/** The defaults of 24 hours, 2 successful runs and 3 failed runs are above the limits. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("workflowsWithoutANumber")
	void eachExaminationGivesNothingWhenOnlyTheDefaultsAreAboveTheLimits(String form, ObjectNode workflow) {
		assertThat(eachExaminationOf(workflow, LOWEST_LIMITS)).allSatisfy(AdminLimitRulesTest::assertNoFinding);
	}

	static Stream<Arguments> workflowsWithoutANumber() {
		ObjectNode withoutSettings = WorkflowFixture.withSettings("{}");
		withoutSettings.remove("settings");
		return Stream.of(arguments("no field settings", withoutSettings),
				arguments("empty settings", WorkflowFixture.withSettings("{}")),
				arguments("an empty full log", WorkflowFixture.withSettings("{ \"fullLog\": {} }")),
				arguments("a full log that is off",
						WorkflowFixture.withSettings("{ \"fullLog\": { \"enabled\": false } }")));
	}

	/**
	 * Some of these numbers need more bits than the number type of the setting. A reader that keeps only the lower bits
	 * reads 1 for 4294967297 and for 18446744073709551617, and 1 is below the limit.
	 */
	@ParameterizedTest(name = "{2} above {5}")
	@CsvSource(delimiter = '|', textBlock = """
			24 | 10 | 86401                | maxDurationSeconds     | runs.max-duration-hours | 24 hours
			24 | 10 | 90000                | maxDurationSeconds     | runs.max-duration-hours | 24 hours
			24 | 10 | 9223372036854775807  | maxDurationSeconds     | runs.max-duration-hours | 24 hours
			24 | 10 | 9223372036854775808  | maxDurationSeconds     | runs.max-duration-hours | 24 hours
			24 | 10 | 18446744073709551617 | maxDurationSeconds     | runs.max-duration-hours | 24 hours
			1  | 10 | 3601                 | maxDurationSeconds     | runs.max-duration-hours | 1 hour
			36 | 10 | 129601               | maxDurationSeconds     | runs.max-duration-hours | 36 hours
			24 | 10 | 11                   | fullLog/keepSuccessful | runs.max-full-logs      | 10
			24 | 10 | 2147483648           | fullLog/keepSuccessful | runs.max-full-logs      | 10
			24 | 10 | 4294967297           | fullLog/keepSuccessful | runs.max-full-logs      | 10
			24 | 10 | 18446744073709551617 | fullLog/keepSuccessful | runs.max-full-logs      | 10
			24 | 2  | 3                    | fullLog/keepSuccessful | runs.max-full-logs      | 2
			24 | 10 | 11                   | fullLog/keepFailed     | runs.max-full-logs      | 10
			24 | 10 | 2147483648           | fullLog/keepFailed     | runs.max-full-logs      | 10
			24 | 10 | 4294967297           | fullLog/keepFailed     | runs.max-full-logs      | 10
			24 | 2  | 3                    | fullLog/keepFailed     | runs.max-full-logs      | 2
			""")
	void examineNewGivesTheErrorWithTheSettingKeyAndTheLimitWhenANumberIsAboveItsLimit(int maxDurationHours,
			int maxFullLogs, String choice, String field, String settingKey, String limit) {
		ObjectNode workflow = WorkflowFixture.withSettings(settingsWith(field, choice));

		CheckResponse make = make(workflow, new AdminSettings(null, maxDurationHours, true, maxFullLogs));

		assertThat(findings(make.errors())).containsExactly(aboveTheLimit(field));
		assertMessage(make.errors().getFirst(), settingKey, limit);
		assertThat(make.errors().getFirst().message()).as("the message without the choice")
			.doesNotContainPattern(wholeWords(choice));
		assertThat(make.warnings()).as("the warnings").isEmpty();
	}

	@Test
	void examineNewGivesTheErrorWithOnlyTheSettingKeyWhenTheFullLogIsOnAndNotPermitted() {
		ObjectNode workflow = WorkflowFixture.withSettings(settingsWith("fullLog/enabled", "true"));

		CheckResponse make = make(workflow, new AdminSettings(null, 24, false, 10));

		assertThat(findings(make.errors())).containsExactly(aboveTheLimit("fullLog/enabled"));
		assertMessage(make.errors().getFirst(), "runs.full-log-permitted", null);
		assertThat(make.warnings()).as("the warnings").isEmpty();
	}

	@Test
	void examineNewGivesEachErrorWhenEachSettingIsIncorrectOrAboveItsLimit() {
		ObjectNode workflow = WorkflowFixture.withSettings("""
				{ "timeZone": "+02:00", "maxDurationSeconds": 90000, "secondStart": "queue",
				  "fullLog": { "enabled": true, "keepSuccessful": 11, "keepFailed": -1 } }
				""").put("name", "");

		CheckResponse make = make(workflow, new AdminSettings(null, 24, false, 10));

		assertThat(findings(make.errors())).containsExactlyInAnyOrder(tuple(null, "/name", "outside-limits"),
				tuple(null, "/settings/timeZone", "invalid-value"), aboveTheLimit("maxDurationSeconds"),
				tuple(null, "/settings/secondStart", "invalid-value"), aboveTheLimit("fullLog/enabled"),
				aboveTheLimit("fullLog/keepSuccessful"),
				tuple(null, "/settings/fullLog/keepFailed", "outside-limits"));
	}

	/**
	 * A choice that is lower than the stored one and still above the limit is a changed choice too. The lower 64 bits of
	 * 18446744073709558816 are 7200, and the lower 32 bits of 4294967304 are 8, the stored choices.
	 */
	@ParameterizedTest(name = "{0} to {1}")
	@CsvSource(delimiter = '|', textBlock = """
			{}                                     | { "maxDurationSeconds": 7200 }                         | maxDurationSeconds
			{ "maxDurationSeconds": 7200 }         | { "maxDurationSeconds": 7201 }                         | maxDurationSeconds
			{ "maxDurationSeconds": 7200 }         | { "maxDurationSeconds": 7199 }                         | maxDurationSeconds
			{ "maxDurationSeconds": 7200 }         | { "maxDurationSeconds": 18446744073709558816 }         | maxDurationSeconds
			{}                                     | { "fullLog": { "keepSuccessful": 8 } }                 | fullLog/keepSuccessful
			{ "fullLog": { "keepSuccessful": 8 } } | { "fullLog": { "keepSuccessful": 7 } }                 | fullLog/keepSuccessful
			{ "fullLog": { "keepSuccessful": 8 } } | { "fullLog": { "keepSuccessful": 4294967304 } }        | fullLog/keepSuccessful
			{ "fullLog": { "keepFailed": 8 } }     | { "fullLog": { "keepSuccessful": 8 } }                 | fullLog/keepSuccessful
			{ "fullLog": { "keepFailed": 8 } }     | { "fullLog": { "keepFailed": 9 } }                     | fullLog/keepFailed
			{ "fullLog": { "keepSuccessful": 8 } } | { "fullLog": { "keepFailed": 8 } }                     | fullLog/keepFailed
			{}                                     | { "fullLog": { "enabled": true } }                     | fullLog/enabled
			{ "fullLog": { "enabled": false } }    | { "fullLog": { "enabled": true } }                     | fullLog/enabled
			{ "fullLog": { "keepFailed": 4 } }     | { "fullLog": { "enabled": true, "keepFailed": 4 } }    | fullLog/enabled
			""")
	void examineGivesTheErrorWhenAChoiceAboveTheLimitIsNewOrChanged(String stored, String sent, String field) {
		CheckResponse change = change(WorkflowFixture.withSettings(stored), WorkflowFixture.withSettings(sent),
				LOWERED_LIMITS);

		assertThat(findings(change.errors())).as("the errors").containsExactly(aboveTheLimit(field));
		assertThat(change.warnings()).as("the warnings").isEmpty();
	}

	/** The change is another workflow name and, in some rows, another choice that is not above its limit. */
	@ParameterizedTest(name = "{0} to {1}")
	@CsvSource(delimiter = '|', textBlock = """
			{ "maxDurationSeconds": 7200 }         | { "maxDurationSeconds": 7200 }                          | maxDurationSeconds     | runs.max-duration-hours  | 1 hour
			{ "maxDurationSeconds": 7200 }         | { "maxDurationSeconds": 7200, "timeZone": "UTC" }       | maxDurationSeconds     | runs.max-duration-hours  | 1 hour
			{ "fullLog": { "keepSuccessful": 8 } } | { "fullLog": { "keepSuccessful": 8, "keepFailed": 4 } } | fullLog/keepSuccessful | runs.max-full-logs       | 5
			{ "fullLog": { "keepFailed": 8 } }     | { "fullLog": { "keepFailed": 8, "enabled": false } }    | fullLog/keepFailed     | runs.max-full-logs       | 5
			{ "fullLog": { "enabled": true } }     | { "fullLog": { "enabled": true, "keepFailed": 4 } }     | fullLog/enabled        | runs.full-log-permitted  |
			""")
	void examineGivesTheWarningAndNoErrorWhenTheChoiceAboveTheLimitHasNoChange(String stored, String sent,
			String field, String settingKey, String limit) {
		CheckResponse change = change(WorkflowFixture.withSettings(stored),
				WorkflowFixture.withSettings(sent).put("name", "Sync orders"), LOWERED_LIMITS);

		assertThat(change.errors()).as("the errors").isEmpty();
		assertThat(findings(change.warnings())).as("the warnings").containsExactly(aboveTheLimit(field));
		assertMessage(change.warnings().getFirst(), settingKey, limit);
		assertNoStoredNumber(change.warnings());
	}

	/** The change differs from the stored choices only in the number for failed runs. */
	@Test
	void examineGivesTheErrorOnlyForTheChangedChoiceWhenEachStoredChoiceIsAboveItsLimit() {
		CheckResponse change = change(WorkflowFixture.withSettings(EACH_CHOICE_ABOVE), WorkflowFixture.withSettings("""
				{ "maxDurationSeconds": 7200, "fullLog": { "enabled": true, "keepSuccessful": 8, "keepFailed": 7 } }
				"""), LOWERED_LIMITS);

		assertThat(findings(change.errors())).as("the errors").containsExactly(aboveTheLimit("fullLog/keepFailed"));
		assertThat(findings(change.warnings())).as("the warnings")
			.containsExactlyInAnyOrder(aboveTheLimit("maxDurationSeconds"), aboveTheLimit("fullLog/enabled"),
					aboveTheLimit("fullLog/keepSuccessful"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{}",
			"{ \"maxDurationSeconds\": 3600,"
					+ " \"fullLog\": { \"enabled\": false, \"keepSuccessful\": 5, \"keepFailed\": 0 } }" })
	void examineGivesNothingWhenTheChangeRemovesTheChoicesOrTheLimitsPermitThem(String sent) {
		CheckResponse change = change(WorkflowFixture.withSettings(EACH_CHOICE_ABOVE),
				WorkflowFixture.withSettings(sent), LOWERED_LIMITS);

		assertNoFinding(change);
	}

	/** The stored zone name is unknown, as after a change to another Java. A read does not examine it. */
	@Test
	void warningsOfGivesAWarningWithTheLimitForEachStoredChoiceWhenEachOneIsAboveItsLimit() {
		CheckResponse read = read(WorkflowFixture.withSettings("""
				{ "timeZone": "Mars/Phobos", "maxDurationSeconds": 7200, "secondStart": "skip",
				  "fullLog": { "enabled": true, "keepSuccessful": 8, "keepFailed": 9 } }
				"""), LOWERED_LIMITS);

		assertThat(read.errors()).as("the errors").isEmpty();
		assertThat(findings(read.warnings())).as("the warnings")
			.containsExactlyInAnyOrder(aboveTheLimit("maxDurationSeconds"), aboveTheLimit("fullLog/enabled"),
					aboveTheLimit("fullLog/keepSuccessful"), aboveTheLimit("fullLog/keepFailed"));
		assertMessage(warningAt("maxDurationSeconds", read), "runs.max-duration-hours", "1 hour");
		assertMessage(warningAt("fullLog/enabled", read), "runs.full-log-permitted", null);
		assertMessage(warningAt("fullLog/keepSuccessful", read), "runs.max-full-logs", "5");
		assertMessage(warningAt("fullLog/keepFailed", read), "runs.max-full-logs", "5");
		assertNoStoredNumber(read.warnings());
	}

	/** The result has 100 errors or less, and the nodes have 101. */
	@Test
	void examineNewGivesTheErrorOfTheSettingWhenTheNodesHaveMoreErrorsThanTheResultHasSpaceFor() {
		ObjectNode workflow = withNodesAndSettings(101, "{ \"type\": \"parallel\", \"colour\": \"red\" }",
				settingsWith("maxDurationSeconds", "90000"));

		CheckResponse make = make(workflow, DEFAULT_LIMITS);

		assertThat(findings(make.errors())).hasSize(100).contains(aboveTheLimit("maxDurationSeconds"));
	}

	/** The result has 100 warnings or less. Each of the 51 nodes has 2 branches without a node, so it has 2 warnings. */
	@Test
	void examineAndWarningsOfGiveTheWarningOfTheSettingWhenTheNodesHaveMoreWarningsThanTheResultHasSpaceFor() {
		ObjectNode workflow = withNodesAndSettings(51, "{ \"type\": \"parallel\" }",
				settingsWith("maxDurationSeconds", "7200"));

		assertThat(List.of(change(workflow, workflow, LOWERED_LIMITS), read(workflow, LOWERED_LIMITS)))
			.allSatisfy(result -> {
				assertThat(result.errors()).as("the errors").isEmpty();
				assertThat(findings(result.warnings())).as("the warnings")
					.hasSize(100)
					.contains(aboveTheLimit("maxDurationSeconds"));
			});
	}

	/** The workflow as a new workflow, as a change that adds its settings, and as a stored workflow. */
	private static List<CheckResponse> eachExaminationOf(ObjectNode workflow, AdminSettings limits) {
		return List.of(make(workflow, limits), change(WorkflowFixture.withSettings("{}"), workflow, limits),
				read(workflow, limits));
	}

	private static CheckResponse make(ObjectNode workflow, AdminSettings limits) {
		return WorkflowRules
			.examineNew(bodyOf(workflow), limits, UnaryOperator.identity(), UnaryOperator.identity(),
					GlobalVariableRules::eachUsable, Optional.empty())
			.toResponse();
	}

	/** Examines the sent workflow as a change of the stored one by its owner. */
	private static CheckResponse change(ObjectNode stored, ObjectNode sent, AdminSettings limits) {
		Map<String, Object> storedFields = bodyOf(stored).fields();
		Map<?, ?> draft = (Map<?, ?>) storedFields.get("draft");
		Map<String, Object> storedNodes = new HashMap<>();
		((Map<?, ?>) draft.get("nodes")).forEach((alias, node) -> storedNodes.put((String) alias, node));
		return WorkflowRules
			.examine(bodyOf(sent), WorkflowSettings.of((Map<?, ?>) storedFields.get("settings")), storedNodes,
					(List<?>) draft.get("order"), true, limits, UnaryOperator.identity(), UnaryOperator.identity(),
					GlobalVariableRules::eachUsable)
			.toResponse();
	}

	private static CheckResponse read(ObjectNode stored, AdminSettings limits) {
		return WorkflowRules
			.warningsOf(bodyOf(stored), limits, UnaryOperator.identity(), UnaryOperator.identity(),
					GlobalVariableRules::eachUsable)
			.toResponse();
	}

	private static WorkflowBody bodyOf(ObjectNode workflow) {
		return WorkflowBody.parse(workflow.toString().getBytes(UTF_8)).orElseThrow();
	}

	/** The JSON text of settings with 1 choice, for example of the field {@code fullLog/keepFailed}. */
	private static String settingsWith(String field, String choice) {
		String[] names = field.split("/");
		return names.length == 1 ? "{ \"" + field + "\": " + choice + " }"
				: "{ \"" + names[0] + "\": { \"" + names[1] + "\": " + choice + " } }";
	}

	/** A workflow with the number of equal nodes. */
	private static ObjectNode withNodesAndSettings(int number, String node, String settings) {
		Map<String, String> nodes = new LinkedHashMap<>();
		for (int i = 0; i < number; i++) {
			nodes.put("parallel_" + i, node);
		}
		ObjectNode workflow = WorkflowFixture.withNodes(nodes);
		workflow.set("settings", WorkflowFixture.withSettings(settings).get("settings"));
		return workflow;
	}

	private static List<Tuple> findings(List<CheckResponse.Entry> entries) {
		return entries.stream().map(entry -> tuple(entry.alias(), entry.path(), entry.code())).toList();
	}

	/** The finding of the setting, without an alias. */
	private static Tuple aboveTheLimit(String field) {
		return tuple(null, "/settings/" + field, CODE);
	}

	private static CheckResponse.Entry warningAt(String field, CheckResponse result) {
		return result.warnings()
			.stream()
			.filter(warning -> warning.path().equals("/settings/" + field))
			.findFirst()
			.orElseThrow();
	}

	private static void assertNoFinding(CheckResponse result) {
		assertThat(result.errors()).as("the errors").isEmpty();
		assertThat(result.warnings()).as("the warnings").isEmpty();
	}

	/** @param limit the number of the limit, for example {@code 24 hours}; {@code null} for a limit without a number */
	private static void assertMessage(CheckResponse.Entry finding, String settingKey, String limit) {
		assertThat(finding.position()).as("the position").isNull();
		assertThat(finding.message()).as("the message").contains(settingKey);
		if (limit == null) {
			assertThat(finding.message()).as("the message without a number").doesNotContainPattern("\\d");
		}
		else {
			assertThat(finding.message()).as("the message").containsPattern(wholeWords(limit));
		}
	}

	/** No message shows a stored choice above {@link #LOWERED_LIMITS}: 7200 seconds, 8 or 9 full logs. */
	private static void assertNoStoredNumber(List<CheckResponse.Entry> findings) {
		assertThat(findings).extracting(CheckResponse.Entry::message)
			.as("the messages without a stored number")
			.allSatisfy(message -> assertThat(message).doesNotContainPattern(wholeWords("(7200|8|9)")));
	}

	/** Finds the text only as whole words: 1 is not in 10, and 1 hour is not in 1 hours. */
	private static String wholeWords(String text) {
		return "\\b" + text + "\\b";
	}

}
