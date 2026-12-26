package io.opencelium.execution.node;

import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.testsupport.fake.FakeRunScriptEngine;
import io.opencelium.execution.testsupport.fake.FakeRunValues;

import static io.opencelium.execution.testsupport.assertion.NodeAssertions.assertOnlyError;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.errorsOf;
import static io.opencelium.execution.testsupport.fake.FakeRunScriptEngine.returning;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.fill;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.postWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.scriptOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withCalculationLimits;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The result of a script in a field has the limits of a calculation. Above them, the node has {@code above-limit} at the
 * script, so it sends no request, and the result does not fill the memory of the process. No other script of the node starts
 * then.
 */
class NodeScriptResultLimitTest {

	private static final String SCRIPT_IN_A_BODY = "/draft/nodes/updateTicket_1/request/body/ticket/$oc_script";

	/** A small text with 1,000,000 lists: its value needs more than 10 MB. */
	private static final String MANY_LISTS = "[" + "[],".repeat(1_000_000) + "\"hidden4711\"]";

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final NodeAction action = actionWith(EVALUATION_THREADS);

	private final NodeInput node = node("updateTicket_1",
			postWith("\"request\": { \"body\": { \"ticket\": " + scriptOf("return tickets;", "{}") + " } }"));

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	@Test
	void fillGivesAboveLimitAtTheScriptWhenItsResultHasMoreThan1000Levels() {
		assertInstanceOf(FilledNode.class, resultOf(node, levels(1_000)));
		assertOnlyError(SCRIPT_IN_A_BODY, NodeErrorCode.ABOVE_LIMIT, resultOf(node, levels(1_001)));
	}

	@Test
	void fillGivesAboveLimitAtTheScriptWhenTheValueOfItsResultNeedsMoreMemoryThanACalculationCanHave() {
		NodeInput withLittleMemory = withCalculationLimits(node, new CalculationLimits(10, 5));

		assertOnlyError(SCRIPT_IN_A_BODY, NodeErrorCode.ABOVE_LIMIT, resultOf(withLittleMemory, MANY_LISTS));
	}

	@Test
	void fillGivesAboveLimitWithThePossibleCausesWhenTheResultIsANumberWithMoreThan1000Digits() {
		NodeFillResult result = resultOf(node, "7".repeat(1_001));

		assertOnlyError(SCRIPT_IN_A_BODY, NodeErrorCode.ABOVE_LIMIT, result);
		String message = errorsOf(result).getFirst().message();
		assertAll(() -> assertTrue(message.contains("too many levels"), message),
				() -> assertTrue(message.contains("too many digits"), message),
				() -> assertTrue(message.contains("more memory or more time"), message));
	}

	/** JSON permits the number, but no number of the engine has such an exponent. */
	@Test
	void fillGivesWrongResultAtTheScriptWhenTheEngineCannotKeepTheExponentOfItsResult() {
		assertOnlyError(SCRIPT_IN_A_BODY, NodeErrorCode.WRONG_RESULT, resultOf(node, "1e99999999999"));
	}

	/** Which of the 2 scripts starts first is free. */
	@Test
	void fillStartsNoOtherScriptWhenTheResultOfAScriptIsTooLarge() {
		FakeRunScriptEngine engine = returning(levels(1_001));
		String script = scriptOf("return tickets;", "{}");
		NodeInput with2Scripts = node("updateTicket_1",
				postWith("\"request\": { \"body\": { \"first\": " + script + ", \"second\": " + script + " } }"));

		NodeFillResult result = fill(action, with2Scripts, List.of(), new FakeRunValues(), engine);

		assertEquals(1, engine.runs().size(), "the scripts that started");
		assertEquals(1, errorsOf(result).size(), "the number of the errors");
	}

	private NodeFillResult resultOf(NodeInput filled, String result) {
		return fill(action, filled, List.of(), new FakeRunValues(), returning(result));
	}

	private static String levels(int number) {
		return "[".repeat(number) + "]".repeat(number);
	}

}
