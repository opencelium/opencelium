package io.opencelium.execution.node;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.script.ScriptLimits;
import io.opencelium.execution.script.ScriptOutcome;
import io.opencelium.execution.script.ScriptOutcome.Limit;
import io.opencelium.execution.script.ScriptRunner;
import io.opencelium.execution.testsupport.fake.FakeRunScriptEngine;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fixture.CalculationFixture;

import static io.opencelium.execution.testsupport.assertion.NodeAssertions.HIDDEN;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.assertOnlyError;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.errorsOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static java.time.ZoneOffset.UTC;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A failed script makes its script node incorrect. The only error is at the node, and it tells why the script failed:
 * <ul>
 * <li>{@code script-failed} has the error name and the line in the code. The line is missing when the script engine gives
 * none.</li>
 * <li>{@code wrong-result} and {@code above-limit} have no error name and no line.</li>
 * <li>The message of {@code above-limit} has the setting key and the value of the limit. When the process has less memory
 * than the setting permits, the message names the process.</li>
 * </ul>
 * Each error has the round of its node and a message. No error shows a value of the run: the input of the script has the
 * text {@code hidden4711}. A fake script engine gives the outcome of the script, and it reads no JavaScript.
 */
class ScriptNodeErrorTest {

	private static final String ALIAS = "script_1";

	private static final String NODE = "/draft/nodes/script_1";

	private static final String TITLE = "{#getTickets_1.rs.body.$.title}";

	private static final List<Integer> ROUND = List.of(37);

	/** The code has 3 lines. */
	private static final String SCRIPT_NODE = """
			{ "type": "script", "inputs": { "title": "{#getTickets_1.rs.body.$.title}" },
			  "code": "const ticket = null;\\n\\nticket.title = title;" }""";

	@Test
	void executeGivesScriptFailedWithTheErrorNameAndTheLineWhenTheCodeStopsWithAnError() {
		ScriptNodeResult result = execute(new ScriptOutcome.Failed("TypeError", 3));

		assertOnlyError(NODE, NodeErrorCode.SCRIPT_FAILED, result);
		assertEquals(error(NodeErrorCode.SCRIPT_FAILED, 3, "TypeError"), withoutMessage(result));
	}

	@Test
	void executeGivesScriptFailedWithoutALineWhenTheScriptEngineGivesNone() {
		ScriptNodeResult result = execute(new ScriptOutcome.Failed("RangeError", null));

		assertOnlyError(NODE, NodeErrorCode.SCRIPT_FAILED, result);
		assertEquals(error(NodeErrorCode.SCRIPT_FAILED, null, "RangeError"), withoutMessage(result));
	}

	@Test
	void executeGivesTheNameErrorAndNoValueOfTheRunWhenTheCodePutsAValueIntoTheName() {
		ScriptNodeResult result = execute(new ScriptOutcome.Failed(HIDDEN, 3));

		assertOnlyError(NODE, NodeErrorCode.SCRIPT_FAILED, result);
		assertEquals(error(NodeErrorCode.SCRIPT_FAILED, 3, "Error"), withoutMessage(result));
	}

	@Test
	void executeGivesWrongResultWhenTheScriptGivesNoValue() {
		ScriptNodeResult result = execute(new ScriptOutcome.WrongResult());

		assertOnlyError(NODE, NodeErrorCode.WRONG_RESULT, result);
		assertEquals(error(NodeErrorCode.WRONG_RESULT, null, null), withoutMessage(result));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource({ "TIME, 45, runs.max-script-seconds", "MEMORY, 256, runs.max-script-memory-mb" })
	void executeGivesAboveLimitWithTheSettingKeyAndTheValueWhenTheScriptIsAboveALimitOfTheRun(Limit limit, int value,
			String settingKey) {
		ScriptNodeResult result = execute(new ScriptOutcome.AboveLimit(limit, value));

		assertOnlyError(NODE, NodeErrorCode.ABOVE_LIMIT, result);
		assertEquals(error(NodeErrorCode.ABOVE_LIMIT, null, null), withoutMessage(result));
		assertMessageHas(settingKey, result);
		assertMessageHas(String.valueOf(value), result);
	}

	@Test
	void executeGivesAboveLimitThatNamesTheProcessWhenTheProcessHasLessMemoryThanTheRunPermits() {
		ScriptNodeResult result = execute(new ScriptOutcome.AboveLimit(Limit.PROCESS_MEMORY, 96));

		assertOnlyError(NODE, NodeErrorCode.ABOVE_LIMIT, result);
		assertEquals(error(NodeErrorCode.ABOVE_LIMIT, null, null), withoutMessage(result));
		assertMessageHas("process", result);
		assertMessageHas("96", result);
	}

	/** Executes the node 1 time in a round of a LOOP. The script engine gives this outcome. */
	private static ScriptNodeResult execute(ScriptOutcome outcome) {
		ScriptNodeAction action = new ScriptNodeAction(CalculationFixture.calculation(),
				new ScriptRunner(FakeRunScriptEngine.thatRuns(outcome), new ScriptLimits(45, 256), UTC, new RunStop()));
		return action.execute(action.prepare(node(ALIAS, SCRIPT_NODE)), ROUND, new FakeRunValues().withValue(TITLE, HIDDEN));
	}

	/** @return the expected error of the node, without its message */
	private static NodeError error(NodeErrorCode code, Integer line, String name) {
		return new NodeError(ALIAS, ROUND, NODE, code, null, null, line, name, "", null);
	}

	/** @return the only error of the node, without its message */
	private static NodeError withoutMessage(ScriptNodeResult result) {
		NodeError error = errorsOf(result).getFirst();
		return new NodeError(error.alias(), error.round(), error.path(), error.code(), error.reason(), error.position(),
				error.line(), error.error(), "", error.element());
	}

	private static void assertMessageHas(String part, ScriptNodeResult result) {
		String message = errorsOf(result).getFirst().message();
		assertTrue(message.contains(part), "\"" + part + "\" is not in the message: " + message);
	}

}
