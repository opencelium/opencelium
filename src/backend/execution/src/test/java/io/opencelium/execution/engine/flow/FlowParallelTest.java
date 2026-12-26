package io.opencelium.execution.engine.flow;

import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.common.workflow.OrderEntry.If;
import io.opencelium.common.workflow.OrderEntry.Parallel;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.testsupport.fixture.FlowFixture;
import io.opencelium.execution.testsupport.fixture.StopPoint;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The flow executes the branches of a Parallel at the same time:
 * <ul>
 * <li>The first nodes of all branches are open together. The Parallel itself is done before the first of them.</li>
 * <li>Each branch executes its entries in sequence, and it does not wait for a node of another branch.</li>
 * <li>The entry after the Parallel starts after the end of all branches, and not after the first one that ends.</li>
 * </ul>
 * A fake executes the nodes and holds them until the test lets them end, so the branches end in the order of the test. No
 * test waits for a time.
 */
class FlowParallelTest {

	private static final FlowEnd COMPLETED = new FlowEnd(RunEndState.COMPLETED, List.of());

	private final FlowFixture flow = new FlowFixture();

	@ParameterizedTest(name = "{0} ends first")
	@CsvSource({ "notify_1, closeTicket_1", "closeTicket_1, notify_1" })
	void walkStartsTheNextEntryAfterBothBranchesWhenTheirNodesAreOpenTogether(String first, String last)
			throws Exception {
		StopPoint firstNode = flow.nodes().hold(first);
		StopPoint lastNode = flow.nodes().hold(last);

		flow.start(List.of(
				new Parallel("parallel_1", List.of(List.of(new Step("notify_1")), List.of(new Step("closeTicket_1")))),
				new Step("sendReport_1")));
		flow.awaitOpen(firstNode, lastNode);
		List<String> open = flow.steps();
		firstNode.letItGoOnToItsEnd();
		flow.awaitTheWait();
		lastNode.letItGoOn();

		assertEquals(COMPLETED, flow.end());
		assertEquals(List.of("node-started parallel_1", "node-ended parallel_1 done null"), open.subList(0, 2));
		assertEquals(Set.of("node-started notify_1", "node-started closeTicket_1"), Set.copyOf(open.subList(2, 4)));
		assertEquals(List.of("node-ended " + first + " done 200", "node-ended " + last + " done 200",
				"node-started sendReport_1", "node-ended sendReport_1 done 200"), flow.stepsAfterTheOpenPoints());
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("emptyBranches")
	void walkExecutesTheOtherBranchAndTheNextEntryWhenABranchIsEmpty(String empty, List<List<OrderEntry>> branches,
			List<String> stepsOfTheBranches) throws Exception {
		assertEquals(COMPLETED, flow.walk(List.of(new Parallel("parallel_1", branches), new Step("sendReport_1"))));

		assertEquals(Stream.of(List.of("node-started parallel_1", "node-ended parallel_1 done null"), stepsOfTheBranches,
				List.of("node-started sendReport_1", "node-ended sendReport_1 done 200")).flatMap(List::stream).toList(),
				flow.steps());
	}

	static Stream<Arguments> emptyBranches() {
		List<OrderEntry> branch = List.of(new Step("notify_1"));
		List<String> stepsOfTheBranch = List.of("node-started notify_1", "node-ended notify_1 done 200");
		return Stream.of(arguments("the first branch", List.of(List.of(), branch), stepsOfTheBranch),
				arguments("the second branch", List.of(branch, List.of()), stepsOfTheBranch),
				arguments("each branch", List.of(List.of(), List.of()), List.of()));
	}

	/** The next node of a branch does not wait for the slow node of the other branch. */
	@Test
	void walkExecutesTheNextNodeOfABranchWhenTheNodeOfTheOtherBranchIsStillOpen() throws Exception {
		StopPoint slow = flow.nodes().hold("closeTicket_1");
		StopPoint second = flow.nodes().hold("archive_1");

		flow.start(List.of(new Parallel("parallel_1",
				List.of(List.of(new Step("notify_1"), new Step("archive_1")), List.of(new Step("closeTicket_1"))))));
		flow.awaitOpen(slow, second);
		List<String> whileBothAreOpen = flow.steps();
		second.letItGoOnToItsEnd();
		flow.awaitTheWait();
		slow.letItGoOn();

		assertEquals(COMPLETED, flow.end());
		assertTrue(flow.nodes().stepsBefore("archive_1").contains("node-ended notify_1 done 200"),
				"the first node of the branch ends before the second one");
		assertFalse(whileBothAreOpen.contains("node-ended closeTicket_1 done 200"), "the end of the slow node");
		assertEquals(List.of("node-ended archive_1 done 200", "node-ended closeTicket_1 done 200"),
				flow.stepsAfterTheOpenPoints());
	}

	/**
	 * The 3 first nodes are open together. The entry after the inner Parallel waits only for the 2 inner branches, and the
	 * entry after the outer Parallel waits for all of them.
	 */
	@Test
	void walkWaitsOnlyForTheBranchesOfEachParallelWhenAParallelIsInABranch() throws Exception {
		StopPoint inner = flow.nodes().hold("createCI_1");
		StopPoint otherInner = flow.nodes().hold("createCI_2");
		StopPoint afterTheInner = flow.nodes().hold("notify_1");
		StopPoint outer = flow.nodes().hold("closeTicket_1");

		flow.start(List.of(new Parallel("parallel_1",
				List.of(List.of(
						new Parallel("parallel_2", List.of(List.of(new Step("createCI_1")), List.of(new Step("createCI_2")))),
						new Step("notify_1")), List.of(new Step("closeTicket_1")))),
				new Step("sendReport_1")));
		flow.awaitOpen(inner, otherInner, outer);
		inner.letItGoOnToItsEnd();
		otherInner.letItGoOnToItsEnd();
		flow.awaitOpen(afterTheInner);
		afterTheInner.letItGoOnToItsEnd();
		flow.awaitTheWait();
		outer.letItGoOn();

		assertEquals(COMPLETED, flow.end());
		assertTrue(
				flow.nodes()
					.stepsBefore("notify_1")
					.containsAll(List.of("node-ended createCI_1 done 200", "node-ended createCI_2 done 200")),
				"the inner branches end before the entry after them");
		assertEquals(List.of("node-ended notify_1 done 200", "node-ended closeTicket_1 done 200",
				"node-started sendReport_1", "node-ended sendReport_1 done 200"), flow.stepsAfterTheOpenPoints());
	}

	/** The 2 conditions are calculated on 2 threads, and each branch follows its own one. */
	@Test
	void walkFollowsTheConditionOfEachBranchWhenAnIfIsInEachBranch() throws Exception {
		flow.conditions().with("if_1", true).with("if_2", false);

		assertEquals(COMPLETED, flow.walk(List.of(new Parallel("parallel_1",
				List.of(List.of(new If("if_1", List.of(new Step("createCI_1")), List.of(new Step("skipTicket_1")))),
						List.of(new If("if_2", List.of(new Step("notify_1")), List.of(new Step("closeTicket_1")))))))));

		assertEquals(Set.of("node-started parallel_1", "node-ended parallel_1 done null", "node-started if_1",
				"node-ended if_1 done null then", "node-started createCI_1", "node-ended createCI_1 done 200",
				"node-started if_2", "node-ended if_2 done null else", "node-started closeTicket_1",
				"node-ended closeTicket_1 done 200"), Set.copyOf(flow.steps()));
	}

}
