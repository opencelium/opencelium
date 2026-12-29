package io.opencelium.execution.engine.flow;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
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
import io.opencelium.execution.testsupport.fixture.FlowFixture;
import io.opencelium.execution.testsupport.fixture.StopPoint;

import static io.opencelium.execution.testsupport.fixture.FlowFixture.statusCode404;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class FlowOpenRoundsTest {

	private static final FlowEnd COMPLETED = new FlowEnd(RunEndState.COMPLETED, List.of());

	private static final FlowEnd STOPPED = new FlowEnd(RunEndState.STOPPED, List.of());

	/// No entry comes after the LOOP. So only the LOOP itself can tell the run that the stop prevented some of its rounds.
	private static final List<OrderEntry> ONLY_A_LOOP = List.of(new Loop("loop_1", List.of(new Step("createCI_1"))));

	private static final List<OrderEntry> ONE_NODE = List.of(new Loop("loop_1", List.of(new Step("createCI_1"))),
			new Step("sendReport_1"));

	private static final List<OrderEntry> TWO_NODES = List.of(
			new Loop("loop_1", List.of(new Step("createCI_1"), new Step("notify_1"))), new Step("sendReport_1"));

	private static final List<OrderEntry> A_LOOP_IN_A_LOOP = List
		.of(new Loop("loop_1", List.of(new Loop("loop_2", List.of(new Step("createPort_1"))))));

	private final FlowFixture flow = new FlowFixture();

	@Test
	void walkStartsTheNextRoundOnlyAtTheEndOf1OpenRoundWhenTheListHas5ElementsAndTheConcurrencyIs3() throws Exception {
		flow.loops().with("loop_1", 5, 3);
		List<StopPoint> rounds = holdEachRound("createCI_1", 5);

		flow.start(ONE_NODE);
		flow.awaitOpen(rounds.get(0), rounds.get(1), rounds.get(2));
		flow.awaitTheRest();
		assertEquals(Set.of("[0]", "[1]", "[2]"), startedRoundsOf("createCI_1"), "the rounds that open first");

		rounds.get(1).letItGoOn();
		flow.awaitOpen(rounds.get(3));
		flow.awaitTheRest();
		assertEquals(Set.of("[0]", "[1]", "[2]", "[3]"), startedRoundsOf("createCI_1"), "the rounds after 1 end");
		assertEquals(List.of("round-ended loop_1 loop_1[1]"), endedRounds(), "the ended rounds after 1 end");

		rounds.get(3).letItGoOn();
		flow.awaitOpen(rounds.get(4));
		flow.awaitTheRest();
		assertEquals(List.of("round-ended loop_1 loop_1[1]", "round-ended loop_1 loop_1[3]"), endedRounds(),
				"the ended rounds after 2 ends");

		letGoOnInThisOrder(rounds, 0, 2, 4);
		assertEquals(COMPLETED, flow.end());
	}

	@Test
	void walkStartsTheNextEntryOnlyAfterTheFirstRoundWhenTheRoundsEndInTheOtherOrder() throws Exception {
		flow.loops().with("loop_1", 3, 3);
		List<StopPoint> rounds = holdEachRound("createCI_1", 3);

		flow.start(ONE_NODE);
		flow.awaitOpen(rounds.toArray(StopPoint[]::new));
		letGoOnInThisOrder(rounds, 2, 1);
		flow.awaitTheRest();
		rounds.get(0).letItGoOn();

		assertEquals(COMPLETED, flow.end());
		assertSteps("""
				node-ended createCI_1 done 200 loop_1[2]
				round-ended loop_1 loop_1[2]
				node-ended createCI_1 done 200 loop_1[1]
				round-ended loop_1 loop_1[1]
				node-ended createCI_1 done 200 loop_1[0]
				round-ended loop_1 loop_1[0]
				node-ended loop_1 done null
				node-started sendReport_1
				node-ended sendReport_1 done 200
				""", flow.stepsAfterTheOpenPoints());
		assertEquals(List.of("start loop_1 []", "round-ended loop_1 [2]", "round-ended loop_1 [1]",
				"round-ended loop_1 [0]", "ended loop_1 []"), flow.loops().calls());
	}

	@Test
	void walkOpensEachRoundOneTimeWhenTheListHasFewerElementsThanTheConcurrency() throws Exception {
		flow.loops().with("loop_1", 2, 50);
		List<StopPoint> rounds = holdEachRound("createCI_1", 2);

		flow.start(ONLY_A_LOOP);
		flow.awaitOpen(rounds.toArray(StopPoint[]::new));
		letGoOnInThisOrder(rounds, 0, 1);

		assertEquals(COMPLETED, flow.end());
		assertSteps("""
				node-ended createCI_1 done 200 loop_1[0]
				round-ended loop_1 loop_1[0]
				node-ended createCI_1 done 200 loop_1[1]
				round-ended loop_1 loop_1[1]
				node-ended loop_1 done null
				""", flow.stepsAfterTheOpenPoints());
	}

	@Test
	void walkStartsTheNextNodeOfARoundWhenTheFirstNodeOfAnotherRoundIsStillOpen() throws Exception {
		flow.loops().with("loop_1", 2, 2);
		StopPoint slow = flow.nodes().hold("createCI_1", List.of(0));
		StopPoint second = flow.nodes().hold("notify_1", List.of(1));

		flow.start(TWO_NODES);
		flow.awaitOpen(slow, second);
		second.letItGoOn();
		flow.awaitTheStep("round-ended loop_1 loop_1[1]");
		slow.letItGoOn();

		assertEquals(COMPLETED, flow.end());
		assertSteps("""
				node-ended notify_1 done 200 loop_1[1]
				round-ended loop_1 loop_1[1]
				node-ended createCI_1 done 200 loop_1[0]
				node-started notify_1 loop_1[0]
				node-ended notify_1 done 200 loop_1[0]
				round-ended loop_1 loop_1[0]
				node-ended loop_1 done null
				node-started sendReport_1
				node-ended sendReport_1 done 200
				""", flow.stepsAfterTheOpenPoints());
	}

	@Test
	void walkStartsNoNewRoundAndWaitsForBothOpenNodesWhenTheNodeOfAnotherRoundFails() throws Exception {
		flow.loops().with("loop_1", 5, 3);
		StopPoint first = flow.nodes().hold("createCI_1", List.of(0));
		StopPoint failing = flow.nodes().hold("createCI_1", List.of(1), failingWith404("createCI_1"));
		StopPoint last = flow.nodes().hold("createCI_1", List.of(2));

		flow.start(TWO_NODES);
		flow.awaitOpen(first, failing, last);
		failing.letItGoOn();
		flow.awaitTheStep("node-ended createCI_1 failed 404 loop_1[1]");
		last.letItGoOn();
		flow.awaitTheStep("node-ended createCI_1 done 200 loop_1[2]");
		flow.awaitTheRest();
		first.letItGoOn();

		assertEquals(failedWith(statusCode404("createCI_1", List.of(1))), flow.end());
		assertSteps("""
				node-ended createCI_1 failed 404 loop_1[1]
				node-ended createCI_1 done 200 loop_1[2]
				node-ended createCI_1 done 200 loop_1[0]
				node-ended loop_1 stopped null
				""", flow.stepsAfterTheOpenPoints());
		assertEquals(List.of("start loop_1 []", "ended loop_1 []"), flow.loops().calls());
	}

	/// No round waits for its start, so only the failed round itself shows that the LOOP is not done.
	@Test
	void walkStopsTheLoopWhenEachOtherRoundCameToItsEndAndNoRoundRemains() throws Exception {
		flow.loops().with("loop_1", 3, 3);
		StopPoint first = flow.nodes().hold("createCI_1", List.of(0));
		StopPoint failing = flow.nodes().hold("createCI_1", List.of(1), failingWith404("createCI_1"));
		StopPoint last = flow.nodes().hold("createCI_1", List.of(2));

		flow.start(ONLY_A_LOOP);
		flow.awaitOpen(first, failing, last);
		first.letItGoOn();
		flow.awaitTheStep("round-ended loop_1 loop_1[0]");
		failing.letItGoOn();
		flow.awaitTheStep("node-ended createCI_1 failed 404 loop_1[1]");
		last.letItGoOn();

		assertEquals(failedWith(statusCode404("createCI_1", List.of(1))), flow.end());
		assertSteps("""
				node-ended createCI_1 done 200 loop_1[0]
				round-ended loop_1 loop_1[0]
				node-ended createCI_1 failed 404 loop_1[1]
				node-ended createCI_1 done 200 loop_1[2]
				round-ended loop_1 loop_1[2]
				node-ended loop_1 stopped null
				""", flow.stepsAfterTheOpenPoints());
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("outcomesWithAnError")
	void walkGivesTheErrorsInTheOrderOfTheEndsWhenTheLastRoundFailsBeforeTheFirst(String onError, NodeOutcome outcome,
			FlowEnd expected) throws Exception {
		flow.loops().with("loop_1", 3, 3);
		StopPoint first = flow.nodes().hold("createCI_1", List.of(0), () -> outcome);
		StopPoint middle = flow.nodes().hold("createCI_1", List.of(1));
		StopPoint last = flow.nodes().hold("createCI_1", List.of(2), () -> outcome);

		flow.start(ONLY_A_LOOP);
		flow.awaitOpen(first, middle, last);
		last.letItGoOn();
		flow.awaitTheStep("node-ended createCI_1 failed 404 loop_1[2]");
		first.letItGoOn();
		flow.awaitTheStep("node-ended createCI_1 failed 404 loop_1[0]");
		middle.letItGoOn();

		assertEquals(expected, flow.end());
	}

	static Stream<Arguments> outcomesWithAnError() {
		ReportedError error = statusCode404("createCI_1");
		List<ReportedError> inTheOrderOfTheEnds = List.of(statusCode404("createCI_1", List.of(2)),
				statusCode404("createCI_1", List.of(0)));
		return Stream.of(
				arguments("continue", new NodeOutcome.FailedAndContinues(404, error),
						new FlowEnd(RunEndState.COMPLETED, List.of(), inTheOrderOfTheEnds)),
				arguments("stop", new NodeOutcome.Failed(404, List.of(error)),
						new FlowEnd(RunEndState.FAILED, inTheOrderOfTheEnds)));
	}

	@Test
	void walkStartsNoNewRoundWhenTheUserStopsTheRunDuring3OpenRounds() throws Exception {
		flow.loops().with("loop_1", 5, 3);
		List<StopPoint> rounds = holdEachRound("createCI_1", 5);

		flow.start(ONLY_A_LOOP);
		flow.awaitOpen(rounds.get(0), rounds.get(1), rounds.get(2));
		flow.stopSign().stopByUser();
		letGoOnInThisOrder(rounds, 1, 0, 2);

		assertEquals(STOPPED, flow.end());
		assertSteps("""
				node-ended createCI_1 done 200 loop_1[1]
				round-ended loop_1 loop_1[1]
				node-ended createCI_1 done 200 loop_1[0]
				round-ended loop_1 loop_1[0]
				node-ended createCI_1 done 200 loop_1[2]
				round-ended loop_1 loop_1[2]
				node-ended loop_1 stopped null
				""", flow.stepsAfterTheOpenPoints());
	}

	/// The thread of the first ended round looks for a next one after the stop. This look prevents nothing.
	@Test
	void walkCompletesTheRunWhenTheUserStopsItDuringTheLast2OpenRounds() throws Exception {
		flow.loops().with("loop_1", 2, 2);
		List<StopPoint> rounds = holdEachRound("createCI_1", 2);

		flow.start(ONLY_A_LOOP);
		flow.awaitOpen(rounds.toArray(StopPoint[]::new));
		flow.stopSign().stopByUser();
		letGoOnInThisOrder(rounds, 1, 0);

		assertEquals(COMPLETED, flow.end());
		assertSteps("""
				node-ended createCI_1 done 200 loop_1[1]
				round-ended loop_1 loop_1[1]
				node-ended createCI_1 done 200 loop_1[0]
				round-ended loop_1 loop_1[0]
				node-ended loop_1 done null
				""", flow.stepsAfterTheOpenPoints());
	}

	@ParameterizedTest(name = "the JVM makes the thread: {0}")
	@ValueSource(booleans = { true, false })
	void walkGivesAnInternalErrorAndWaitsForTheOpenRoundWhenTheThreadOfTheNextRoundDoesNotStart(boolean isMade)
			throws Exception {
		flow.loops().with("loop_1", 3, 2);
		StopPoint open = flow.nodes().hold("createCI_1", List.of(0));
		flow.withThreadsOfTheBranches(onlyTheFirstThreadStarts(open, isMade));

		flow.start(ONE_NODE);
		flow.awaitOpen(open);
		flow.awaitTheStop();
		flow.awaitTheRest();
		open.letItGoOn();

		assertOnlyAnInternalError(flow.end());
		assertSteps("""
				node-ended createCI_1 done 200 loop_1[0]
				round-ended loop_1 loop_1[0]
				node-ended loop_1 stopped null
				""", flow.stepsAfterTheOpenPoints());
		assertEquals(List.of("start loop_1 []", "round-ended loop_1 [0]", "ended loop_1 []"), flow.loops().calls());
	}

	@Test
	void walkGivesAnInternalErrorAndWaitsForTheOpenRoundWhenAnotherRoundHasAFaultOutsideItsNode() throws Exception {
		flow.loops().with("loop_1", 3, 2);
		flow.conditions().with("if_1", List.of(0), true).with("if_1", List.of(1), false).with("if_1", List.of(2), true);
		StopPoint open = flow.nodes().hold("createCI_1", List.of(0));
		StopPoint fault = new StopPoint();
		flow.reports().atTheStartOfTheNode("skipTicket_1", () -> {
			fault.run();
			throw new OutOfMemoryError("No space.");
		});

		flow.start(List.of(new Loop("loop_1",
				List.of(new If("if_1", List.of(new Step("createCI_1")), List.of(new Step("skipTicket_1"))))),
				new Step("sendReport_1")));
		flow.awaitOpen(open, fault);
		fault.letItGoOn();
		flow.awaitTheStop();
		open.letItGoOn();

		assertOnlyAnInternalError(flow.end());
		assertSteps("""
				node-ended createCI_1 done 200 loop_1[0]
				round-ended loop_1 loop_1[0]
				node-ended loop_1 stopped null
				""", flow.stepsAfterTheOpenPoints());
	}

	@ParameterizedTest(name = "concurrency {0} in the outer LOOP and {1} in the inner LOOP")
	@MethodSource("concurrencyOf2Loops")
	void walkCountsTheOpenRoundsOfEachExecutionOfALoopWhenALoopIsInALoop(int outer, int inner, Set<String> openFirst,
			List<Integer> ended, List<Integer> next) throws Exception {
		flow.loops().with("loop_1", 3, outer).with("loop_2", 3, inner);
		List<List<Integer>> all = IntStream.range(0, 9).mapToObj(i -> List.of(i / 3, i % 3)).toList();
		List<StopPoint> points = all.stream().map(rounds -> flow.nodes().hold("createPort_1", rounds)).toList();

		flow.start(A_LOOP_IN_A_LOOP);
		flow.awaitOpen(all.stream()
			.filter(rounds -> openFirst.contains(rounds.toString()))
			.map(rounds -> points.get(all.indexOf(rounds)))
			.toArray(StopPoint[]::new));
		flow.awaitTheRest();
		assertEquals(openFirst, startedRoundsOf("createPort_1"), "the rounds that open first");

		points.get(all.indexOf(ended)).letItGoOn();
		flow.awaitOpen(points.get(all.indexOf(next)));
		flow.awaitTheRest();
		assertEquals(Stream.concat(openFirst.stream(), Stream.of(next.toString())).collect(Collectors.toSet()),
				startedRoundsOf("createPort_1"), "the rounds after 1 end");

		points.forEach(StopPoint::letItGoOn);
		assertEquals(COMPLETED, flow.end());
		assertEquals(9, startedRoundsOf("createPort_1").size(), "the rounds at the end");
	}

	static Stream<Arguments> concurrencyOf2Loops() {
		return Stream.of(arguments(1, 2, Set.of("[0, 0]", "[0, 1]"), List.of(0, 0), List.of(0, 2)),
				arguments(2, 1, Set.of("[0, 0]", "[1, 0]"), List.of(1, 0), List.of(1, 1)),
				arguments(2, 2, Set.of("[0, 0]", "[0, 1]", "[1, 0]", "[1, 1]"), List.of(0, 1), List.of(0, 2)));
	}

	@Test
	void walkStartsNoNewRoundOfEachLoopWhen2BranchesHaveALoopAndANodeOf1LoopFails() throws Exception {
		flow.loops().with("loop_1", 3, 2).with("loop_2", 3, 2);
		List<StopPoint> rounds = holdEachRound("createCI_1", 3);
		StopPoint open = flow.nodes().hold("createPort_1", List.of(0));
		StopPoint failing = flow.nodes().hold("createPort_1", List.of(1), failingWith404("createPort_1"));

		flow.start(List.of(new Parallel("parallel_1",
				List.of(List.of(new Loop("loop_1", List.of(new Step("createCI_1")))),
						List.of(new Loop("loop_2", List.of(new Step("createPort_1"))))))));
		flow.awaitOpen(rounds.get(0), rounds.get(1), open, failing);
		failing.letItGoOn();
		flow.awaitTheStep("node-ended createPort_1 failed 404 loop_2[1]");
		letGoOnInThisOrder(rounds, 1, 0);
		flow.awaitTheStep("node-ended loop_1 stopped null");
		open.letItGoOn();

		assertEquals(failedWith(statusCode404("createPort_1", List.of(1))), flow.end());
		assertSteps("""
				node-ended createPort_1 failed 404 loop_2[1]
				node-ended createCI_1 done 200 loop_1[1]
				round-ended loop_1 loop_1[1]
				node-ended createCI_1 done 200 loop_1[0]
				round-ended loop_1 loop_1[0]
				node-ended loop_1 stopped null
				node-ended createPort_1 done 200 loop_2[0]
				round-ended loop_2 loop_2[0]
				node-ended loop_2 stopped null
				""", flow.stepsAfterTheOpenPoints());
	}

	private List<StopPoint> holdEachRound(String alias, int rounds) {
		return IntStream.range(0, rounds).mapToObj(round -> flow.nodes().hold(alias, List.of(round))).toList();
	}

	private void letGoOnInThisOrder(List<StopPoint> rounds, int... numbers) {
		for (int number : numbers) {
			rounds.get(number).letItGoOn();
			flow.awaitTheStep("round-ended loop_1 loop_1[" + number + "]");
		}
	}

	private Set<String> startedRoundsOf(String alias) {
		return flow.steps()
			.stream()
			.filter(step -> step.startsWith("node-started " + alias + " "))
			.map(step -> step.substring(step.indexOf('[')))
			.collect(Collectors.toSet());
	}

	private List<String> endedRounds() {
		return flow.steps().stream().filter(step -> step.startsWith("round-ended ")).toList();
	}

	private static ThreadFactory onlyTheFirstThreadStarts(StopPoint open, boolean isMade) {
		AtomicBoolean isFirst = new AtomicBoolean(true);
		return work -> {
			if (isFirst.getAndSet(false)) {
				return Thread.ofPlatform().daemon().unstarted(work);
			}
			if (!isMade) {
				throw noThreadAfter(open);
			}
			return new Thread(work) {

				@Override
				public void start() {
					throw noThreadAfter(open);
				}

			};
		};
	}

	private static OutOfMemoryError noThreadAfter(StopPoint open) {
		open.lookUntilTheThreadIsHere();
		return new OutOfMemoryError("No thread.");
	}

	private static Supplier<NodeOutcome> failingWith404(String alias) {
		return () -> new NodeOutcome.Failed(404, List.of(statusCode404(alias)));
	}

	private static FlowEnd failedWith(ReportedError error) {
		return new FlowEnd(RunEndState.FAILED, List.of(error));
	}

	/// A fault outside a node can give its error with or without an alias, so only its code counts.
	private static void assertOnlyAnInternalError(FlowEnd end) {
		assertEquals(RunEndState.FAILED, end.state());
		assertEquals(List.of("internal-error"), end.errors().stream().map(ReportedError::code).toList());
	}

	private static void assertSteps(String expected, List<String> steps) {
		assertEquals(expected, String.join("\n", steps) + "\n");
	}

}
