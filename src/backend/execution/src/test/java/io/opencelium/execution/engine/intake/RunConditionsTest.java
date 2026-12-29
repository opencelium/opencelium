package io.opencelium.execution.engine.intake;

import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.workflow.OrderEntry.If;
import io.opencelium.common.workflow.OrderEntry.Parallel;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.data.ExecutionData;
import io.opencelium.execution.engine.flow.ConditionOutcome;
import io.opencelium.execution.node.ConditionScriptAction;
import io.opencelium.execution.node.NodeInput;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.script.ScriptLimits;
import io.opencelium.execution.script.ScriptRunner;
import io.opencelium.execution.testsupport.fake.FakeRunScriptEngine;
import io.opencelium.execution.testsupport.fixture.CalculationFixture;
import io.opencelium.execution.testsupport.fixture.RunFixture;
import io.opencelium.execution.testsupport.fixture.RunStartFixture;

import static io.opencelium.execution.testsupport.fixture.JsonFixture.valueOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.scriptOf;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * After the condition of an IF, the run can delete each value that no later node reads. So the end of the reads comes for
 * the IF itself and for each node in the branch that does not execute, also in an IF and in a Parallel there. The nodes of
 * the selected branch and the nodes after the IF can still read their values. An expression and a script have the same
 * effect. The execution data refuses a second end of the reads of a node, so the test asks for one to find out if the first
 * one came.
 */
class RunConditionsTest {

	private static final String CONDITION = "{#global.limit} == 5";

	private static final String NODES_OF_THEN = "createCI_1";

	private static final String NODES_OF_ELSE = "if_2 skipTicket_1 closeTicket_1 notify_1 if_3 archive_1";

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	/**
	 * <pre>
	 * if_1    then: createCI_1
	 *         else: if_2 (then: skipTicket_1   else: closeTicket_1)
	 *               parallel_1 (branch 0: notify_1   branch 1: if_3 (then: archive_1))
	 * </pre>
	 */
	private static final If DECISION = new If("if_1", List.of(new Step("createCI_1")),
			List.of(new If("if_2", List.of(new Step("skipTicket_1")), List.of(new Step("closeTicket_1"))),
					new Parallel("parallel_1", List.of(List.of(new Step("notify_1")),
							List.of(new If("if_3", List.of(new Step("archive_1")), List.of()))))));

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	@ParameterizedTest(name = "the limit is {0}: {1}")
	@CsvSource({ "5, true", "6, false" })
	void calculateEndsTheReadsOfTheIfAndOfTheOtherBranchWhenTheConditionHasATruthValue(int limit, boolean value) {
		assertEndsTheReadsOfTheIfAndOfTheOtherBranch(
				new ReadyCondition.OfExpression(CalculationFixture.prepared(CONDITION), "/draft/nodes/if_1/condition"),
				limit, value);
	}

	@ParameterizedTest(name = "the script returns {0}")
	@ValueSource(booleans = { true, false })
	void calculateEndsTheReadsOfTheIfAndOfTheOtherBranchWhenAScriptReturnsATruthValue(boolean value) {
		ConditionScriptAction action = new ConditionScriptAction(CalculationFixture.calculation(),
				new ScriptRunner(FakeRunScriptEngine.returning(String.valueOf(value)), new ScriptLimits(5, 128),
						ZoneOffset.UTC, new RunStop()));
		NodeInput node = new NodeInput("if_1", "/draft/nodes/if_1",
				Map.of("type", "if", "condition",
						valueOf(scriptOf("return limit === 5;", "{ \"limit\": \"{#global.limit}\" }"))),
				RunFixture.DEFAULT_LIMITS, CalculationFixture.DEFAULT_LIMITS, Map.of());

		assertEndsTheReadsOfTheIfAndOfTheOtherBranch(new ReadyCondition.OfScript(action.prepare(node), action),
				value ? 5 : 6, value);
	}

	/**
	 * @param condition the condition of {@code if_1}
	 * @param limit     the global variable that each node reads, also the IF
	 * @param value     the expected truth value of the condition
	 */
	private static void assertEndsTheReadsOfTheIfAndOfTheOtherBranch(ReadyCondition condition, int limit, boolean value) {
		String ended = "if_1 " + (value ? NODES_OF_ELSE : NODES_OF_THEN);
		String open = (value ? NODES_OF_THEN : NODES_OF_ELSE) + " sendReport_1";
		Map<String, List<String>> references = new HashMap<>();
		Stream.of(ended, open).flatMap(RunConditionsTest::aliases)
			.forEach(alias -> references.put(alias, List.of("{#global.limit}")));
		try (ExecutionData data = new ExecutionData(EVALUATION_THREADS, RunStartFixture.aStart(references)
			.withOrder(List.of(DECISION, new Step("sendReport_1")))
			.withGlobalVariable("limit", limit)
			.build())) {
			RunConditions conditions = new RunConditions(CalculationFixture.calculation(),
					CalculationFixture.DEFAULT_LIMITS, Map.of("if_1", condition), data, new RunStop());

			assertEquals(new ConditionOutcome.Calculated(value), conditions.calculate(DECISION, List.of()));

			aliases(ended).forEach(alias -> assertThrows(IllegalStateException.class,
					() -> data.readsEnded(alias, List.of()), "a second end of the reads of " + alias));
			aliases(open).forEach(alias -> assertDoesNotThrow(() -> data.readsEnded(alias, List.of()),
					"the first end of the reads of " + alias));
		}
	}

	private static Stream<String> aliases(String text) {
		return Stream.of(text.split(" "));
	}

}
