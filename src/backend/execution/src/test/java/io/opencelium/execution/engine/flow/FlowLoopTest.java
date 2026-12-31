package io.opencelium.execution.engine.flow;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.common.workflow.OrderEntry.If;
import io.opencelium.common.workflow.OrderEntry.Loop;
import io.opencelium.common.workflow.OrderEntry.Parallel;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.testsupport.fake.FakeConditions;
import io.opencelium.execution.testsupport.fake.FakeNodes;
import io.opencelium.execution.testsupport.fake.NoReports;
import io.opencelium.execution.testsupport.fake.RecordedReports;
import io.opencelium.execution.testsupport.fixture.FlowFixture;
import io.opencelium.execution.testsupport.fixture.StopPoint;

import static io.opencelium.execution.testsupport.assertion.MemoryAssertions.assertKeepsLessThan;
import static io.opencelium.execution.testsupport.assertion.ReportedErrorAssertions.assertErrors;
import static io.opencelium.execution.testsupport.fixture.FlowFixture.statusCode404;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class FlowLoopTest {

	private static final int LONGEST_WAIT_SECONDS = 10;

	private static final List<Integer> NO_ROUND = List.of();

	private static final FlowEnd COMPLETED = new FlowEnd(RunEndState.COMPLETED, List.of());

	private static final FlowEnd STOPPED = new FlowEnd(RunEndState.STOPPED, List.of());

	/// No entry comes after the LOOP. So only the LOOP itself can tell the run that the stop prevented some of its rounds.
	private static final List<OrderEntry> ONLY_A_LOOP = List.of(new Loop("loop_1", List.of(new Step("createCI_1"))));

	private static final List<OrderEntry> ONE_NODE = List.of(new Loop("loop_1", List.of(new Step("createCI_1"))),
			new Step("sendReport_1"));

	private static final List<OrderEntry> TWO_NODES = List.of(
			new Loop("loop_1", List.of(new Step("createCI_1"), new Step("notify_1"))), new Step("sendReport_1"));

	private static final List<OrderEntry> A_LOOP_IN_A_LOOP = List.of(new Loop("loop_1",
			List.of(new Loop("loop_2", List.of(new Step("createPort_1"))), new Step("closeCI_1"))));

	private final FlowFixture flow = new FlowFixture();

	@Test
	void walkExecutesEachNodeInEachRoundAndThenTheNextEntryWhenTheListHas3Elements() throws Exception {
		flow.loops().with("loop_1", 3);

		assertEquals(COMPLETED, flow.walk(TWO_NODES));

		assertSteps("""
				node-started loop_1
				loop-has-rounds loop_1 3
				node-started createCI_1 loop_1[0]
				node-ended createCI_1 done 200 loop_1[0]
				node-started notify_1 loop_1[0]
				node-ended notify_1 done 200 loop_1[0]
				round-ended loop_1 loop_1[0]
				node-started createCI_1 loop_1[1]
				node-ended createCI_1 done 200 loop_1[1]
				node-started notify_1 loop_1[1]
				node-ended notify_1 done 200 loop_1[1]
				round-ended loop_1 loop_1[1]
				node-started createCI_1 loop_1[2]
				node-ended createCI_1 done 200 loop_1[2]
				node-started notify_1 loop_1[2]
				node-ended notify_1 done 200 loop_1[2]
				round-ended loop_1 loop_1[2]
				node-ended loop_1 done null
				node-started sendReport_1
				node-ended sendReport_1 done 200
				""", flow.steps());
		assertEquals(List.of("start loop_1 []", "round-ended loop_1 [0]", "round-ended loop_1 [1]",
				"round-ended loop_1 [2]", "ended loop_1 []"), flow.loops().calls());
	}

	@Test
	void walkGivesEachInnerRoundBothNumbersWhenALoopIsInALoop() throws Exception {
		flow.loops().with("loop_1", 2).with("loop_2", 2);

		assertEquals(COMPLETED, flow.walk(A_LOOP_IN_A_LOOP));

		assertSteps("""
				node-started loop_1
				loop-has-rounds loop_1 2
				node-started loop_2 loop_1[0]
				loop-has-rounds loop_2 2 loop_1[0]
				node-started createPort_1 loop_1[0, 0]
				node-ended createPort_1 done 200 loop_1[0, 0]
				round-ended loop_2 loop_1[0, 0]
				node-started createPort_1 loop_1[0, 1]
				node-ended createPort_1 done 200 loop_1[0, 1]
				round-ended loop_2 loop_1[0, 1]
				node-ended loop_2 done null loop_1[0]
				node-started closeCI_1 loop_1[0]
				node-ended closeCI_1 done 200 loop_1[0]
				round-ended loop_1 loop_1[0]
				node-started loop_2 loop_1[1]
				loop-has-rounds loop_2 2 loop_1[1]
				node-started createPort_1 loop_1[1, 0]
				node-ended createPort_1 done 200 loop_1[1, 0]
				round-ended loop_2 loop_1[1, 0]
				node-started createPort_1 loop_1[1, 1]
				node-ended createPort_1 done 200 loop_1[1, 1]
				round-ended loop_2 loop_1[1, 1]
				node-ended loop_2 done null loop_1[1]
				node-started closeCI_1 loop_1[1]
				node-ended closeCI_1 done 200 loop_1[1]
				round-ended loop_1 loop_1[1]
				node-ended loop_1 done null
				""", flow.steps());
		assertEquals(List.of("start loop_1 []", "start loop_2 [0]", "round-ended loop_2 [0, 0]",
				"round-ended loop_2 [0, 1]", "ended loop_2 [0]", "round-ended loop_1 [0]", "start loop_2 [1]",
				"round-ended loop_2 [1, 0]", "round-ended loop_2 [1, 1]", "ended loop_2 [1]", "round-ended loop_1 [1]",
				"ended loop_1 []"), flow.loops().calls());
	}

	@Test
	void walkStartsTheNextEntryWithoutARoundWhenTheListIsEmpty() throws Exception {
		flow.loops().with("loop_1", 0);

		assertEquals(COMPLETED, flow.walk(ONE_NODE));

		assertSteps("""
				node-started loop_1
				loop-has-rounds loop_1 0
				node-ended loop_1 done null
				node-started sendReport_1
				node-ended sendReport_1 done 200
				""", flow.steps());
		assertEquals(List.of("start loop_1 []", "ended loop_1 []"), flow.loops().calls());
	}

	@Test
	void walkFailsTheLoopAndStartsNoRoundWhenTheListHasAnError() throws Exception {
		ReportedError error = new ReportedError("loop_1", "/draft/nodes/loop_1/items", "wrong-result", 0,
				"The items accept only a list or null, but their value is a text.");
		flow.loops().with("loop_1", () -> new LoopStart.Failed(List.of(error)));

		assertEquals(new FlowEnd(RunEndState.FAILED, List.of(error)), flow.walk(ONE_NODE));

		assertSteps("""
				node-started loop_1
				node-ended loop_1 failed null
				""", flow.steps());
		assertEquals(List.of("start loop_1 []"), flow.loops().calls());
	}

	@Test
	void walkFailsTheLoopWithAnInternalErrorWhenTheCalculationOfTheListThrows() throws Exception {
		flow.loops().with("loop_1", () -> {
			throw new IllegalStateException("A defect of the test.");
		});

		FlowEnd end = flow.walk(ONE_NODE);

		assertEquals(RunEndState.FAILED, end.state());
		assertErrors(end.errors(), "loop_1 /draft/nodes/loop_1 internal-error");
		assertSteps("""
				node-started loop_1
				node-ended loop_1 failed null
				""", flow.steps());
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("startsAfterAStop")
	void walkStartsNoRoundWhenTheUserStopsTheRunDuringTheCalculationOfTheList(LoopStart start, FlowEnd expected,
			String stepsAfterTheStop, List<String> calls) throws Exception {
		StopPoint calculation = flow.loops().hold("loop_1", () -> start);

		flow.start(ONLY_A_LOOP);
		flow.awaitOpen(calculation);
		flow.stopSign().stopByUser();
		calculation.letItGoOn();

		assertEquals(expected, flow.end());
		assertSteps(stepsAfterTheStop, flow.stepsAfterTheOpenPoints());
		assertEquals(calls, flow.loops().calls());
	}

	static Stream<Arguments> startsAfterAStop() {
		return Stream.of(arguments(new LoopStart.Stopped(), STOPPED, """
				node-ended loop_1 stopped null
				""", List.of("start loop_1 []")), arguments(new LoopStart.Rounds(3, 2), STOPPED, """
				loop-has-rounds loop_1 3
				node-ended loop_1 stopped null
				""", List.of("start loop_1 []", "ended loop_1 []")), arguments(new LoopStart.Rounds(0, 2), COMPLETED, """
				loop-has-rounds loop_1 0
				node-ended loop_1 done null
				""", List.of("start loop_1 []", "ended loop_1 []")));
	}

	@Test
	void walkStartsNoNewRoundAndStopsTheLoopWhenANodeFailsInTheSecondRound() throws Exception {
		flow.loops().with("loop_1", 3);
		failWith404("createCI_1", List.of(1));

		assertEquals(failedWith404("createCI_1", List.of(1)), flow.walk(TWO_NODES));

		assertSteps("""
				node-started loop_1
				loop-has-rounds loop_1 3
				node-started createCI_1 loop_1[0]
				node-ended createCI_1 done 200 loop_1[0]
				node-started notify_1 loop_1[0]
				node-ended notify_1 done 200 loop_1[0]
				round-ended loop_1 loop_1[0]
				node-started createCI_1 loop_1[1]
				node-ended createCI_1 failed 404 loop_1[1]
				node-ended loop_1 stopped null
				""", flow.steps());
		assertEquals(List.of("start loop_1 []", "round-ended loop_1 [0]", "ended loop_1 []"), flow.loops().calls());
	}

	/// The round started each of its entries, so a look at the number of the started entries is not sufficient.
	@ParameterizedTest(name = "{0}")
	@MethodSource("lastEntriesWithoutTheirUsualResult")
	void walkStopsTheLoopWithoutTheEndOfTheRoundWhenTheLastEntryOfTheOnlyRoundHasNoUsualResult(String description,
			OrderEntry last, Function<StopSign, NodeOutcome> outcome, FlowEnd expected, String stepsOfTheRound)
			throws Exception {
		flow.loops().with("loop_1", 1).with("loop_2", 1);
		flow.conditions().with("if_1", true);
		flow.nodes().with("createCI_1", () -> outcome.apply(flow.stopSign()));

		assertEquals(expected, flow.walk(List.of(new Loop("loop_1", List.of(last)))));

		assertSteps("""
				node-started loop_1
				loop-has-rounds loop_1 1
				""" + stepsOfTheRound + """
				node-ended loop_1 stopped null
				""", flow.steps());
		assertEquals(List.of("start loop_1 []", "ended loop_1 []"),
				flow.loops().calls().stream().filter(call -> call.contains("loop_1")).toList());
	}

	static Stream<Arguments> lastEntriesWithoutTheirUsualResult() {
		Step node = new Step("createCI_1");
		Function<StopSign, NodeOutcome> fails = _ -> new NodeOutcome.Failed(404, List.of(statusCode404("createCI_1")));
		Function<StopSign, NodeOutcome> stops = stop -> {
			stop.stopByUser();
			return new NodeOutcome.Stopped(null);
		};
		return Stream.of(arguments("a node that fails", node, fails, failedWith404("createCI_1", List.of(0)), """
				node-started createCI_1 loop_1[0]
				node-ended createCI_1 failed 404 loop_1[0]
				"""), arguments("a node that the user stops", node, stops, STOPPED, """
				node-started createCI_1 loop_1[0]
				node-ended createCI_1 stopped null loop_1[0]
				"""), arguments("a Parallel with the failed node in its first branch",
				new Parallel("parallel_1", List.of(List.of(node), List.of())), fails,
				failedWith404("createCI_1", List.of(0)), """
						node-started parallel_1 loop_1[0]
						node-ended parallel_1 done null loop_1[0]
						node-started createCI_1 loop_1[0]
						node-ended createCI_1 failed 404 loop_1[0]
						"""), arguments("a Parallel with the failed node in its last branch",
				new Parallel("parallel_1", List.of(List.of(), List.of(node))), fails,
				failedWith404("createCI_1", List.of(0)), """
						node-started parallel_1 loop_1[0]
						node-ended parallel_1 done null loop_1[0]
						node-started createCI_1 loop_1[0]
						node-ended createCI_1 failed 404 loop_1[0]
						"""), arguments("an IF with the failed node in its branch",
				new If("if_1", List.of(node), List.of()), fails, failedWith404("createCI_1", List.of(0)), """
						node-started if_1 loop_1[0]
						node-ended if_1 done null then loop_1[0]
						node-started createCI_1 loop_1[0]
						node-ended createCI_1 failed 404 loop_1[0]
						"""), arguments("a LOOP with the failed node in its round", new Loop("loop_2", List.of(node)), fails,
				failedWith404("createCI_1", List.of(0, 0)), """
						node-started loop_2 loop_1[0]
						loop-has-rounds loop_2 1 loop_1[0]
						node-started createCI_1 loop_1[0, 0]
						node-ended createCI_1 failed 404 loop_1[0, 0]
						node-ended loop_2 stopped null loop_1[0]
						"""));
	}

	/// After a failed condition, the flow has an empty list of entries to walk, which looks like a complete round.
	@ParameterizedTest(name = "{0}")
	@MethodSource("blocksWithANode")
	void walkStopsTheLoopWithoutTheEndOfTheRoundWhenTheLastEntryOfTheOnlyRoundIsABlockThatFails(OrderEntry block)
			throws Exception {
		ReportedError error = aMissingValue(block.alias(), NO_ROUND);
		flow.loops().with("loop_1", 1).with("loop_2", () -> new LoopStart.Failed(List.of(error)));
		flow.conditions().with("if_1", () -> new ConditionOutcome.Failed(error));

		assertEquals(new FlowEnd(RunEndState.FAILED, List.of(aMissingValue(block.alias(), List.of(0)))),
				flow.walk(List.of(new Loop("loop_1", List.of(block)))));

		assertSteps("""
				node-started loop_1
				loop-has-rounds loop_1 1
				node-started %1$s loop_1[0]
				node-ended %1$s failed null loop_1[0]
				node-ended loop_1 stopped null
				""".formatted(block.alias()), flow.steps());
		assertEquals(List.of("start loop_1 []", "ended loop_1 []"),
				flow.loops().calls().stream().filter(call -> call.contains("loop_1")).toList());
	}

	static Stream<OrderEntry> blocksWithANode() {
		return Stream.of(new If("if_1", List.of(new Step("createCI_1")), List.of()),
				new Loop("loop_2", List.of(new Step("createCI_1"))));
	}

	@Test
	void walkStopsBothLoopsWhenANodeFailsInAnInnerRound() throws Exception {
		flow.loops().with("loop_1", 2).with("loop_2", 2);
		failWith404("createPort_1", List.of(0, 1));

		assertEquals(failedWith404("createPort_1", List.of(0, 1)), flow.walk(A_LOOP_IN_A_LOOP));

		assertSteps("""
				node-started loop_1
				loop-has-rounds loop_1 2
				node-started loop_2 loop_1[0]
				loop-has-rounds loop_2 2 loop_1[0]
				node-started createPort_1 loop_1[0, 0]
				node-ended createPort_1 done 200 loop_1[0, 0]
				round-ended loop_2 loop_1[0, 0]
				node-started createPort_1 loop_1[0, 1]
				node-ended createPort_1 failed 404 loop_1[0, 1]
				node-ended loop_2 stopped null loop_1[0]
				node-ended loop_1 stopped null
				""", flow.steps());
	}

	@Test
	void walkStartsNoNewRoundWhenTheUserStopsTheRunDuringTheFirstRound() throws Exception {
		flow.loops().with("loop_1", 3);
		StopPoint open = flow.nodes().hold("createCI_1", List.of(0));

		flow.start(ONLY_A_LOOP);
		flow.awaitOpen(open);
		flow.stopSign().stopByUser();
		open.letItGoOn();

		assertEquals(STOPPED, flow.end());
		assertSteps("""
				node-ended createCI_1 done 200 loop_1[0]
				round-ended loop_1 loop_1[0]
				node-ended loop_1 stopped null
				""", flow.stepsAfterTheOpenPoints());
	}

	/// The stop prevents nothing, so the run has the state of its usual end.
	@Test
	void walkCompletesTheRunWhenTheUserStopsItDuringTheLastNodeOfTheLastRound() throws Exception {
		flow.loops().with("loop_1", 2);
		StopPoint last = flow.nodes().hold("createCI_1", List.of(1));

		flow.start(ONLY_A_LOOP);
		flow.awaitOpen(last);
		flow.stopSign().stopByUser();
		last.letItGoOn();

		assertEquals(COMPLETED, flow.end());
		assertSteps("""
				node-ended createCI_1 done 200 loop_1[1]
				round-ended loop_1 loop_1[1]
				node-ended loop_1 done null
				""", flow.stepsAfterTheOpenPoints());
	}

	@Test
	void walkStartsNoNewRoundWhenANodeOfAnotherBranchFails() throws Exception {
		flow.loops().with("loop_1", 3);
		StopPoint open = flow.nodes().hold("createCI_1", List.of(0));
		StopPoint failing = flow.nodes()
			.hold("closeTicket_1", () -> new NodeOutcome.Failed(404, List.of(statusCode404("closeTicket_1"))));

		flow.start(List.of(new Parallel("parallel_1",
				List.of(List.of(new Loop("loop_1", List.of(new Step("createCI_1")))), List.of(new Step("closeTicket_1"))))));
		flow.awaitOpen(open, failing);
		failing.letItGoOnToItsEnd();
		open.letItGoOn();

		assertEquals(new FlowEnd(RunEndState.FAILED, List.of(statusCode404("closeTicket_1"))), flow.end());
		assertSteps("""
				node-ended closeTicket_1 failed 404
				node-ended createCI_1 done 200 loop_1[0]
				round-ended loop_1 loop_1[0]
				node-ended loop_1 stopped null
				""", flow.stepsAfterTheOpenPoints());
	}

	@Test
	void walkExecutesTheNextEntryAndEachOtherRoundWhenANodeContinuesInTheSecondRound() throws Exception {
		flow.loops().with("loop_1", 3);
		continueAfter404("createCI_1", List.of(1));

		assertEquals(completedWith(statusCode404("createCI_1", List.of(1))), flow.walk(TWO_NODES));

		assertSteps("""
				node-started loop_1
				loop-has-rounds loop_1 3
				node-started createCI_1 loop_1[0]
				node-ended createCI_1 done 200 loop_1[0]
				node-started notify_1 loop_1[0]
				node-ended notify_1 done 200 loop_1[0]
				round-ended loop_1 loop_1[0]
				node-started createCI_1 loop_1[1]
				node-ended createCI_1 failed 404 loop_1[1]
				node-started notify_1 loop_1[1]
				node-ended notify_1 done 200 loop_1[1]
				round-ended loop_1 loop_1[1]
				node-started createCI_1 loop_1[2]
				node-ended createCI_1 done 200 loop_1[2]
				node-started notify_1 loop_1[2]
				node-ended notify_1 done 200 loop_1[2]
				round-ended loop_1 loop_1[2]
				node-ended loop_1 done null
				node-started sendReport_1
				node-ended sendReport_1 done 200
				""", flow.steps());
	}

	@Test
	void walkGivesBothNumbersInTheErrorOfEachRoundWhenANodeInALoopInALoopContinuesIn2Rounds() throws Exception {
		flow.loops().with("loop_1", 2).with("loop_2", 2);
		continueAfter404("createPort_1", List.of(0, 1));
		continueAfter404("createPort_1", List.of(1, 0));

		assertEquals(completedWith(statusCode404("createPort_1", List.of(0, 1)),
				statusCode404("createPort_1", List.of(1, 0))), flow.walk(A_LOOP_IN_A_LOOP));
	}

	@Test
	void walkGivesTheMistakesAsTheReasonAndKeepsEachFieldOfTheErrorsWhenANodeContinuesInAnEarlierRound()
			throws Exception {
		flow.loops().with("loop_1", 4);
		flow.nodes()
			.with("createCI_1", List.of(1), () -> new NodeOutcome.FailedAndContinues(200, aFailedLogin(NO_ROUND)))
			.with("createCI_1", List.of(2), () -> new NodeOutcome.Failed(null,
					List.of(aMissingValue("createCI_1", NO_ROUND), aFailedScript(NO_ROUND))));

		assertEquals(
				new FlowEnd(RunEndState.FAILED,
						List.of(aMissingValue("createCI_1", List.of(2)), aFailedScript(List.of(2))),
						List.of(aFailedLogin(List.of(1)))),
				flow.walk(ONE_NODE));
	}

	@Test
	void walkGivesTheRoundInTheInternalErrorWhenANodeHasADefectInTheSecondRound() throws Exception {
		flow.loops().with("loop_1", 3);
		flow.nodes().with("createCI_1", List.of(1), () -> {
			throw new IllegalStateException("A defect of the test.");
		});

		FlowEnd end = flow.walk(ONE_NODE);

		assertErrors(end.errors(), "createCI_1 /draft/nodes/createCI_1 internal-error");
		assertEquals(List.of(1), end.errors().getFirst().rounds());
		assertNotNull(end.errors().getFirst().errorId(), "the error ID");
	}

	@Test
	void walkFollowsTheConditionOfEachRoundWhenAnIfIsInTheLoop() throws Exception {
		flow.loops().with("loop_1", 2);
		flow.conditions().with("if_1", List.of(0), true).with("if_1", List.of(1), false);

		assertEquals(COMPLETED, flow.walk(List.of(new Loop("loop_1",
				List.of(new If("if_1", List.of(new Step("createCI_1")), List.of(new Step("skipTicket_1"))))))));

		assertSteps("""
				node-started loop_1
				loop-has-rounds loop_1 2
				node-started if_1 loop_1[0]
				node-ended if_1 done null then loop_1[0]
				node-started createCI_1 loop_1[0]
				node-ended createCI_1 done 200 loop_1[0]
				round-ended loop_1 loop_1[0]
				node-started if_1 loop_1[1]
				node-ended if_1 done null else loop_1[1]
				node-started skipTicket_1 loop_1[1]
				node-ended skipTicket_1 done 200 loop_1[1]
				round-ended loop_1 loop_1[1]
				node-ended loop_1 done null
				""", flow.steps());
	}

	@Test
	void walkStartsTheNextRoundAfterBothBranchesWhenAParallelIsInTheLoop() throws Exception {
		flow.loops().with("loop_1", 2);

		assertEquals(COMPLETED, flow.walk(List.of(new Loop("loop_1", List.of(new Parallel("parallel_1",
				List.of(List.of(new Step("notify_1")), List.of(new Step("closeTicket_1")))))))));

		List<String> beforeTheSecondRound = flow.nodes().stepsBefore("notify_1[1]");
		assertTrue(beforeTheSecondRound.containsAll(List.of("node-ended notify_1 done 200 loop_1[0]",
				"node-ended closeTicket_1 done 200 loop_1[0]", "round-ended loop_1 loop_1[0]")),
				() -> "both branches of the first round end first: " + beforeTheSecondRound);
		assertTrue(flow.steps().contains("node-ended closeTicket_1 done 200 loop_1[1]"),
				"the second branch executes in the second round");
	}

	@Test
	void walkExecutesTheRoundsOfEachLoopWhen2BranchesHaveALoop() throws Exception {
		flow.loops().with("loop_1", 2).with("loop_2", 1);

		assertEquals(COMPLETED, flow.walk(List.of(new Parallel("parallel_1",
				List.of(List.of(new Loop("loop_1", List.of(new Step("createCI_1")))),
						List.of(new Loop("loop_2", List.of(new Step("createPort_1")))))))));

		assertSteps("""
				node-started loop_1
				loop-has-rounds loop_1 2
				node-started createCI_1 loop_1[0]
				node-ended createCI_1 done 200 loop_1[0]
				round-ended loop_1 loop_1[0]
				node-started createCI_1 loop_1[1]
				node-ended createCI_1 done 200 loop_1[1]
				round-ended loop_1 loop_1[1]
				node-ended loop_1 done null
				""", stepsWith("loop_1"));
		assertSteps("""
				node-started loop_2
				loop-has-rounds loop_2 1
				node-started createPort_1 loop_2[0]
				node-ended createPort_1 done 200 loop_2[0]
				round-ended loop_2 loop_2[0]
				node-ended loop_2 done null
				""", stepsWith("loop_2"));
	}

	/// A run has 20 places for its open nodes. LOOPs that keep a place during their rounds would wait here for all time.
	@Test
	void walkCompletesWhen20LoopsAreOpenBeforeTheFirstNodeStarts() throws Exception {
		CountDownLatch open = new CountDownLatch(20);
		List<List<OrderEntry>> branches = IntStream.range(0, 20)
			.mapToObj(i -> List.<OrderEntry>of(new Loop("loop_" + i, List.of(new Step("createCI_" + i)))))
			.toList();
		IntStream.range(0, 20).forEach(i -> flow.loops().with("loop_" + i, () -> {
			open.countDown();
			await(open);
			return new LoopStart.Rounds(1, 1);
		}));

		assertEquals(COMPLETED, flow.walk(List.of(new Parallel("parallel_1", branches))));

		assertEquals(20, flow.steps().stream().filter(step -> step.startsWith("node-ended createCI_")).count(),
				"the nodes that ended");
	}

	/// 1 object for each ended round needs 1.6 MB or more.
	@ParameterizedTest(name = "concurrency {0}")
	@ValueSource(ints = { 1, 3 })
	void walkKeepsNoObjectOfAnEndedRoundWhenTheListHas100000Elements(int concurrency) throws Exception {
		Map<Integer, StopPoint> lastRounds = IntStream.range(100_000 - concurrency, 100_000)
			.boxed()
			.collect(Collectors.toMap(Function.identity(), _ -> new StopPoint()));
		LoopExecution loops = new LoopExecution() {

			@Override
			public boolean runsAScript(String loop) {
				return false;
			}

			@Override
			public LoopStart start(String loop, List<Integer> rounds) {
				return new LoopStart.Rounds(100_000, concurrency);
			}

			@Override
			public void roundEnded(String loop, List<Integer> rounds) {
				StopPoint lastRound = lastRounds.get(rounds.getFirst());
				if (lastRound != null) {
					lastRound.run();
				}
			}

			@Override
			public void ended(String loop, List<Integer> rounds) {
			}

		};
		List<OrderEntry> order = List
			.of(new Loop("loop_1", List.of(new Parallel("parallel_1", List.of(List.of(), List.of())))));
		FutureTask<FlowEnd> walk = new FutureTask<>(
				() -> new Flow("r-81f2", new FakeNodes(new RecordedReports()), new FakeConditions(), loops, new NoReports(),
						Thread.ofVirtual().factory(), new StopSign(), FlowFixture.NO_CONNECTORS)
					.walk(order));

		assertKeepsLessThan(1_000_000, () -> {
			Thread.ofVirtual().start(walk);
			lastRounds.values().forEach(lastRound -> awaitTheRoundOrTheEnd(lastRound, walk));
			return walk;
		});

		assertTrue(lastRounds.values().stream().allMatch(StopPoint::isReached), "the last rounds are open together");
		lastRounds.values().forEach(StopPoint::letItGoOn);
		assertEquals(COMPLETED, walk.get(LONGEST_WAIT_SECONDS, TimeUnit.SECONDS));
	}

	private static void awaitTheRoundOrTheEnd(StopPoint round, FutureTask<FlowEnd> walk) {
		long start = System.nanoTime();
		while (!round.isReached() && !walk.isDone()) {
			assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(LONGEST_WAIT_SECONDS),
					"the flow comes to the last rounds");
			Thread.onSpinWait();
		}
	}

	private static void await(CountDownLatch open) {
		try {
			assertTrue(open.await(LONGEST_WAIT_SECONDS, TimeUnit.SECONDS), "20 LOOPs are open together");
		}
		catch (InterruptedException interrupted) {
			throw new IllegalStateException(interrupted);
		}
	}

	private void failWith404(String alias, List<Integer> rounds) {
		flow.nodes().with(alias, rounds, () -> new NodeOutcome.Failed(404, List.of(statusCode404(alias))));
	}

	private void continueAfter404(String alias, List<Integer> rounds) {
		flow.nodes().with(alias, rounds, () -> new NodeOutcome.FailedAndContinues(404, statusCode404(alias)));
	}

	private static FlowEnd failedWith404(String alias, List<Integer> rounds) {
		return new FlowEnd(RunEndState.FAILED, List.of(statusCode404(alias, rounds)));
	}

	private static FlowEnd completedWith(ReportedError... acceptedErrors) {
		return new FlowEnd(RunEndState.COMPLETED, List.of(), List.of(acceptedErrors));
	}

	private static ReportedError aMissingValue(String alias, List<Integer> rounds) {
		return new ReportedError(alias, "/draft/nodes/" + alias, "missing-value", 4, null, null, "no-place", null, null,
				null, "The run has no value here.", rounds);
	}

	private static ReportedError aFailedScript(List<Integer> rounds) {
		return new ReportedError("createCI_1", "/draft/nodes/createCI_1/request/body/$oc_script", "script-failed", null, 3,
				"TypeError", null, null, null, null, "The script stopped with an error.", rounds);
	}

	private static ReportedError aFailedLogin(List<Integer> rounds) {
		return new ReportedError("createCI_1", "/draft/nodes/createCI_1", "status-code", null, null, null, null, "login",
				401, null, "An authentication step got the status code 401.", rounds);
	}

	private List<String> stepsWith(String loop) {
		return flow.steps().stream().filter(step -> step.contains(loop)).toList();
	}

	private static void assertSteps(String expected, List<String> steps) {
		assertEquals(expected, String.join("\n", steps) + "\n");
	}

}
