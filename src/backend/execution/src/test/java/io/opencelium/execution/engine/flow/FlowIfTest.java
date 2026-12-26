package io.opencelium.execution.engine.flow;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.common.workflow.OrderEntry.If;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.testsupport.assertion.NodeAssertions;
import io.opencelium.execution.testsupport.fixture.FlowFixture;
import io.opencelium.execution.testsupport.fixture.StopPoint;

import static io.opencelium.execution.testsupport.assertion.ReportedErrorAssertions.assertErrors;
import static io.opencelium.execution.testsupport.fixture.FlowFixture.statusCode404;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * The flow calculates the condition of an IF and executes the nodes of 1 of its 2 branches:
 * <ul>
 * <li>The value {@code true} selects {@code then}, and {@code false} selects {@code else}. The report of the end of the IF
 * has the branch, and it comes after the condition and before the first node of the branch.</li>
 * <li>No node of the other branch starts, and no condition of an IF in it is calculated.</li>
 * <li>The next entry starts after the last node of the branch, also when the branch is empty.</li>
 * <li>A condition with an error fails the IF, without a branch. A node in a branch with an error fails only this node, and
 * the IF stays done. The run is failed in the 2 cases, and no later node starts.</li>
 * </ul>
 * Fakes give the conditions and execute the nodes, so no request goes out.
 */
class FlowIfTest {

	private static final List<OrderEntry> ORDER = List.of(new Step("getTickets_1"),
			new If("if_1", List.of(new Step("createCI_1")), List.of(new Step("skipTicket_1"))), new Step("sendReport_1"));

	/**
	 * <pre>
	 * if_1        then: createCI_1, if_2 (then: notify_1   else: closeTicket_1), archive_1     else: skipTicket_1
	 * sendReport_1
	 * </pre>
	 */
	private static final List<OrderEntry> AN_IF_IN_AN_IF = List.of(
			new If("if_1",
					List.of(new Step("createCI_1"),
							new If("if_2", List.of(new Step("notify_1")), List.of(new Step("closeTicket_1"))),
							new Step("archive_1")),
					List.of(new Step("skipTicket_1"))),
			new Step("sendReport_1"));

	private static final FlowEnd COMPLETED = new FlowEnd(RunEndState.COMPLETED, List.of());

	private final FlowFixture flow = new FlowFixture();

	@Test
	void walkExecutesOnlyTheNodesOfElseWhenTheConditionIsFalse() throws Exception {
		flow.conditions().with("if_1", false);

		assertEquals(COMPLETED, flow.walk(ORDER));

		assertEquals(List.of("node-started getTickets_1", "node-ended getTickets_1 done 200", "node-started if_1",
				"node-ended if_1 done null else", "node-started skipTicket_1", "node-ended skipTicket_1 done 200",
				"node-started sendReport_1", "node-ended sendReport_1 done 200"), flow.steps());
	}

	@Test
	void walkExecutesOnlyTheNodesOfThenWhenTheConditionIsTrue() throws Exception {
		flow.conditions().with("if_1", true);

		assertEquals(COMPLETED, flow.walk(ORDER));

		assertEquals(List.of("node-started getTickets_1", "node-ended getTickets_1 done 200", "node-started if_1",
				"node-ended if_1 done null then", "node-started createCI_1", "node-ended createCI_1 done 200",
				"node-started sendReport_1", "node-ended sendReport_1 done 200"), flow.steps());
	}

	/** A condition can need some seconds, and an OpenCelium user sees the IF as running in this time. */
	@Test
	void walkReportsNoEndOfTheIfWhenItsConditionIsNotCalculatedYet() throws Exception {
		StopPoint calculation = flow.conditions().hold("if_1", () -> new ConditionOutcome.Calculated(true));

		flow.start(ORDER);
		flow.awaitOpen(calculation);

		assertEquals(List.of("node-started getTickets_1", "node-ended getTickets_1 done 200", "node-started if_1"),
				flow.steps());
		calculation.letItGoOn();
		assertEquals(COMPLETED, flow.end());
	}

	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource({ "true, then", "false, else" })
	void walkStartsTheNextEntryWhenTheSelectedBranchIsEmpty(boolean condition, String branch) throws Exception {
		flow.conditions().with("if_1", condition);

		assertEquals(COMPLETED, flow.walk(List.of(new If("if_1", List.of(), List.of()), new Step("sendReport_1"))));

		assertEquals(List.of("node-started if_1", "node-ended if_1 done null " + branch, "node-started sendReport_1",
				"node-ended sendReport_1 done 200"), flow.steps());
	}

	@Test
	void walkFollowsTheBranchOfEachIfWhenAnIfIsInTheSelectedBranch() throws Exception {
		flow.conditions().with("if_1", true).with("if_2", false);

		assertEquals(COMPLETED, flow.walk(AN_IF_IN_AN_IF));

		assertEquals(List.of("node-started if_1", "node-ended if_1 done null then", "node-started createCI_1",
				"node-ended createCI_1 done 200", "node-started if_2", "node-ended if_2 done null else",
				"node-started closeTicket_1", "node-ended closeTicket_1 done 200", "node-started archive_1",
				"node-ended archive_1 done 200", "node-started sendReport_1", "node-ended sendReport_1 done 200"),
				flow.steps());
	}

	@Test
	void walkCalculatesNoConditionInTheOtherBranchWhenAnIfIsThere() throws Exception {
		flow.conditions().with("if_1", false);

		assertEquals(COMPLETED, flow.walk(AN_IF_IN_AN_IF));

		assertEquals(List.of("if_1"), flow.conditions().calculated());
		assertEquals(List.of("node-started if_1", "node-ended if_1 done null else", "node-started skipTicket_1",
				"node-ended skipTicket_1 done 200", "node-started sendReport_1", "node-ended sendReport_1 done 200"),
				flow.steps());
	}

	@Test
	void walkFailsTheIfAndTheRunWithTheErrorOfTheConditionWhenItGivesNoTruthValue() throws Exception {
		ReportedError error = new ReportedError("if_1", "/draft/nodes/if_1/condition", "wrong-result", 0,
				"The condition accepts only true or false, but its value is a text.");
		flow.conditions().with("if_1", () -> new ConditionOutcome.Failed(error));

		assertEquals(new FlowEnd(RunEndState.FAILED, List.of(error)), flow.walk(ORDER));

		assertEquals(List.of("node-started getTickets_1", "node-ended getTickets_1 done 200", "node-started if_1",
				"node-ended if_1 failed null"), flow.steps());
	}

	/** The text of the fault has a value of the run. */
	@Test
	void walkFailsTheRunWithAnInternalErrorAtTheIfWhenTheCalculationThrows() throws Exception {
		flow.conditions().with("if_1", () -> {
			throw new OutOfMemoryError("No space for " + NodeAssertions.HIDDEN + ".");
		});

		FlowEnd end = flow.walk(ORDER);

		assertEquals(RunEndState.FAILED, end.state());
		assertErrors(end.errors(), "if_1 /draft/nodes/if_1 internal-error");
		String errorId = end.errors().getFirst().errorId();
		assertFalse(errorId == null || errorId.isBlank(), "no error ID");
		assertEquals(List.of("node-started getTickets_1", "node-ended getTickets_1 done 200", "node-started if_1",
				"node-ended if_1 failed null"), flow.steps());
	}

	@Test
	void walkFailsOnlyTheNodeAndNotItsIfWhenANodeInTheBranchGets404() throws Exception {
		flow.conditions().with("if_1", true);
		flow.nodes().with("createCI_1", () -> new NodeOutcome.Failed(404, List.of(statusCode404("createCI_1"))));

		assertEquals(new FlowEnd(RunEndState.FAILED, List.of(statusCode404("createCI_1"))), flow.walk(ORDER));

		assertEquals(List.of("node-started getTickets_1", "node-ended getTickets_1 done 200", "node-started if_1",
				"node-ended if_1 done null then", "node-started createCI_1", "node-ended createCI_1 failed 404"),
				flow.steps());
	}

}
