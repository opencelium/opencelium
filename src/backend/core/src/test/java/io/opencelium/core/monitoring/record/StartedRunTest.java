package io.opencelium.core.monitoring.record;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.dao.DataAccessResourceFailureException;

import io.opencelium.common.transport.RequestCounts;
import io.opencelium.core.monitoring.LoopRounds;
import io.opencelium.core.monitoring.NodeExecutions;
import io.opencelium.core.monitoring.NodeRequests;
import io.opencelium.core.monitoring.NodeState;
import io.opencelium.core.monitoring.RunError;
import io.opencelium.core.monitoring.RunNode;
import io.opencelium.core.monitoring.RunState;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * The memory of a started run gives each write only the changes that the run record does not have. A run can have more than
 * 80,000 nodes, so a write of each node in each round would be too much. A failed write loses no change.
 */
class StartedRunTest {

	private static final String RUN = "00000000000000000000000000000001";

	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	private static final Instant LATER = Instant.parse("2030-01-02T02:00:02Z");

	private static final RunNode OPEN = new RunNode(NodeState.RUNNING, START, null, null, null);

	private static final RunNode DONE = new RunNode(NodeState.DONE, START, LATER, 200, null);

	private static final Instant END = Instant.parse("2030-01-02T02:00:09Z");

	private static final Duration LONGEST_DOWNTIME = Duration.ofHours(24);

	private final RunRepository runs = Mockito.mock(RunRepository.class);

	private final StartedRun run = new StartedRun(RUN, START, List.of("getTickets_1", "createCI_1", "notify_1"),
			LONGEST_DOWNTIME);

	private final StartedRun withALoop = new StartedRun(RUN, START,
			List.of("loop_1", "createCI_1", "notify_1", "sendReport_1"), LONGEST_DOWNTIME);

	@BeforeEach
	void theDatabaseAcceptsEachWrite() {
		when(runs.keepRunning(eq(RUN), any(), any())).thenReturn(true);
		when(runs.end(eq(RUN), any(), any(), any(), any(), any())).thenReturn(true);
	}

	@Test
	void writeHasOnlyTheChangedNodeWhenTheRunRecordHasTheStart() {
		run.write(runs);

		run.nodeStarted("getTickets_1", START);
		run.write(runs);

		assertThat(lastNodes()).isEqualTo(new ChangedNodes(Map.of("getTickets_1", OPEN), false));
	}

	@Test
	void writeSendsNothingWhenNoNodeChanged() {
		run.write(runs);

		run.write(runs);

		verify(runs, times(1)).keepRunning(any(), any(), any());
	}

	@Test
	void writeHasTheChangesOfTheFailedWriteWithTheLatestStates() {
		run.write(runs);
		when(runs.keepRunning(eq(RUN), any(), any())).thenThrow(new DataAccessResourceFailureException("no answer"))
			.thenReturn(true);
		run.nodeStarted("getTickets_1", START);
		run.nodeStarted("createCI_1", START);
		assertThatThrownBy(() -> run.write(runs)).isInstanceOf(DataAccessResourceFailureException.class);

		run.nodeEnded("getTickets_1", NodeState.DONE, 200, null, 0, null, LATER);
		run.write(runs);

		assertThat(lastNodes())
			.isEqualTo(new ChangedNodes(Map.of("getTickets_1", DONE, "createCI_1", OPEN), false));
	}

	/** A write that names many nodes 1 by 1 is slow in the database. The names are short, so only their number counts. */
	@Test
	void writeReplacesAllNodesWhenManyNodesChanged() {
		List<String> aliases = IntStream.range(0, 1_000).mapToObj(number -> "node_" + number).toList();
		StartedRun large = new StartedRun(RUN, START, aliases, LONGEST_DOWNTIME);
		large.write(runs);

		aliases.subList(0, 200).forEach(alias -> large.nodeStarted(alias, START));
		large.write(runs);

		ChangedNodes nodes = lastNodes();
		assertThat(nodes.complete()).as("the write replaces the nodes").isTrue();
		assertThat(nodes.byAlias().keySet()).as("the nodes in the sequence of the workflow")
			.containsExactlyElementsOf(aliases);
	}

	/** Long names make a write slow in core, also when it names only some nodes. An OpenCelium user chooses the names. */
	@Test
	void writeReplacesAllNodesWhenSomeNodesWithLongNamesChanged() {
		List<String> aliases = IntStream.range(0, 40).mapToObj(number -> "aLongName".repeat(10) + "_" + number).toList();
		StartedRun longNames = new StartedRun(RUN, START, aliases, LONGEST_DOWNTIME);
		longNames.write(runs);

		aliases.subList(0, 30).forEach(alias -> longNames.nodeStarted(alias, START));
		longNames.write(runs);

		ChangedNodes nodes = lastNodes();
		assertThat(nodes.complete()).as("the write replaces the nodes").isTrue();
		assertThat(nodes.byAlias().keySet()).as("the nodes in the sequence of the workflow")
			.containsExactlyElementsOf(aliases);
	}

	/** Without this, core would write to the deleted run record in each round, for all time. */
	@Test
	void writeSendsNothingMoreAndIsCompleteAtTheEndWhenTheRunRecordIsDeleted() {
		when(runs.keepRunning(eq(RUN), any(), any())).thenReturn(false);
		assertThat(run.write(runs)).as("an open run is complete").isFalse();

		run.nodeStarted("getTickets_1", START);
		assertThat(run.write(runs)).as("an open run is complete").isFalse();
		run.end(RunState.COMPLETED, LATER, List.of(), List.of());

		assertThat(run.write(runs)).as("the ended run is complete").isTrue();
		verify(runs, times(1)).keepRunning(any(), any(), any());
		verifyNoMoreInteractions(runs);
	}

	@Test
	void writeHasTheRoundsOfTheLoopAndTheExecutionsOfItsNodeWhenTheSecondRoundIsOpen() {
		withALoop.nodeStarted("loop_1", START);
		withALoop.loopHasRounds("loop_1", 3);
		execute("createCI_1", NodeState.DONE);
		withALoop.roundEnded("loop_1");
		withALoop.executionStarted("createCI_1", "loop_1", LATER);
		withALoop.write(runs);

		RunNode loop = nodeOf("loop_1");
		assertThat(loop.state()).as("the state of the LOOP").isEqualTo(NodeState.RUNNING);
		assertThat(loop.startedAt()).as("the start of the LOOP").isEqualTo(START);
		assertThat(loop.rounds()).as("the rounds of the LOOP").isEqualTo(new LoopRounds(3, 1));
		assertThat(loop.executions()).as("the executions of the outermost LOOP").isNull();
		RunNode node = nodeOf("createCI_1");
		assertThat(node.state()).as("the state of the node").isEqualTo(NodeState.RUNNING);
		assertThat(node.startedAt()).as("the start of its first execution").isEqualTo(START);
		assertThat(node.executions()).as("its executions").isEqualTo(new NodeExecutions(1, 1, 0, 0));
		assertThat(node.rounds()).as("the rounds of a node that is no LOOP").isNull();
	}

	/** The next round can execute the node again. */
	@Test
	void writeShowsANodeAsRunningWhenItsExecutionsEndedAndItsLoopIsOpen() {
		withALoop.nodeStarted("loop_1", START);
		withALoop.loopHasRounds("loop_1", 3);
		execute("createCI_1", NodeState.FAILED);
		withALoop.write(runs);

		assertThat(nodeOf("createCI_1").state()).as("the state of the node").isEqualTo(NodeState.RUNNING);
		assertThat(nodeOf("createCI_1").executions()).as("its executions").isEqualTo(new NodeExecutions(0, 0, 1, 0));
		assertThat(nodeOf("notify_1")).as("a node without an execution").isEqualTo(RunNode.NOT_STARTED);
	}

	@ParameterizedTest(name = "{0} gives {1}")
	@MethodSource("statesOfTheExecutions")
	void writeGivesTheLastStateOfANodeFromItsExecutionsWhenTheOutermostLoopEnded(List<NodeState> executions,
			NodeState expected, NodeExecutions counts) {
		withALoop.nodeStarted("loop_1", START);
		withALoop.loopHasRounds("loop_1", 3);
		executions.forEach(state -> execute("createCI_1", state));
		withALoop.write(runs);
		withALoop.nodeEnded("loop_1", NodeState.STOPPED, null, null, 0, null, END);
		withALoop.write(runs);

		assertThat(lastNodes().byAlias()).as("the nodes that changed at the end of the LOOP")
			.containsOnlyKeys("loop_1", "createCI_1")
			.containsEntry("loop_1", new RunNode(NodeState.STOPPED, START, END, null, null, null, new LoopRounds(3, 0)))
			.containsEntry("createCI_1", new RunNode(expected, START, LATER, null, null, counts, null));
	}

	static Stream<Arguments> statesOfTheExecutions() {
		return Stream.of(
				arguments(List.of(NodeState.DONE, NodeState.DONE), NodeState.DONE, new NodeExecutions(0, 2, 0, 0)),
				arguments(List.of(NodeState.DONE, NodeState.FAILED, NodeState.DONE), NodeState.FAILED,
						new NodeExecutions(0, 2, 1, 0)),
				arguments(List.of(NodeState.DONE, NodeState.STOPPED), NodeState.STOPPED, new NodeExecutions(0, 1, 0, 1)),
				arguments(List.of(NodeState.FAILED, NodeState.STOPPED), NodeState.FAILED,
						new NodeExecutions(0, 0, 1, 1)));
	}

	@Test
	void writeHasTheExecutionsAndTheSumOfTheRoundsWhenALoopIsInALoop() {
		StartedRun nested = new StartedRun(RUN, START, List.of("loop_1", "loop_2", "createPort_1"),
				LONGEST_DOWNTIME);
		nested.nodeStarted("loop_1", START);
		nested.loopHasRounds("loop_1", 2);
		for (int rounds : new int[] { 2, 1 }) {
			nested.executionStarted("loop_2", "loop_1", START);
			nested.loopHasRounds("loop_2", rounds);
			for (int round = 0; round < rounds; round++) {
				nested.executionStarted("createPort_1", "loop_1", START);
				nested.executionEnded("createPort_1", "loop_1", NodeState.DONE, 0, null, LATER);
				nested.roundEnded("loop_2");
			}
			nested.executionEnded("loop_2", "loop_1", NodeState.DONE, 0, null, LATER);
			nested.roundEnded("loop_1");
		}
		nested.write(runs);

		assertThat(nodeOf("loop_2").state()).as("the state of the inner LOOP").isEqualTo(NodeState.RUNNING);
		assertThat(nodeOf("createPort_1").state()).as("the state of its node").isEqualTo(NodeState.RUNNING);

		nested.nodeEnded("loop_1", NodeState.DONE, null, null, 0, null, END);
		nested.write(runs);

		assertThat(lastNodes().byAlias()).as("the nodes after the end of the outer LOOP")
			.containsEntry("loop_1", new RunNode(NodeState.DONE, START, END, null, null, null, new LoopRounds(2, 2)))
			.containsEntry("loop_2",
					new RunNode(NodeState.DONE, START, LATER, null, null, new NodeExecutions(0, 2, 0, 0), new LoopRounds(3, 3)))
			.containsEntry("createPort_1",
					new RunNode(NodeState.DONE, START, LATER, null, null, new NodeExecutions(0, 3, 0, 0), null));
	}

	@Test
	void writeHasTheRepeatsOfTheNodeWhenItsRequestWentOutAgain() {
		run.nodeStarted("getTickets_1", START);
		run.nodeEnded("getTickets_1", NodeState.DONE, 200, null, 2, null, LATER);
		run.write(runs);

		assertThat(nodeOf("getTickets_1"))
			.isEqualTo(new RunNode(NodeState.DONE, START, LATER, 200, null, null, null, 2));
	}

	@Test
	void writeHasTheSumOfTheRepeatsOfTheEndedExecutionsWhenTheNodeIsInALoop() {
		withALoop.nodeStarted("loop_1", START);
		withALoop.loopHasRounds("loop_1", 4);
		executeWithRepeats("createCI_1", NodeState.DONE, 2);
		executeWithRepeats("createCI_1", NodeState.DONE, 0);
		executeWithRepeats("createCI_1", NodeState.FAILED, 1);
		withALoop.executionStarted("createCI_1", "loop_1", LATER);
		withALoop.write(runs);

		assertThat(nodeOf("createCI_1").repeats()).as("the repeats during the last round").isEqualTo(3);
		assertThat(nodeOf("notify_1").repeats()).as("the repeats of a node without an execution").isZero();

		withALoop.executionEnded("createCI_1", "loop_1", NodeState.DONE, 4, null, LATER);
		withALoop.nodeEnded("loop_1", NodeState.DONE, null, null, 0, null, END);
		withALoop.write(runs);

		assertThat(nodeOf("createCI_1")).as("the node after the end of the LOOP")
			.isEqualTo(new RunNode(NodeState.FAILED, START, LATER, null, null, new NodeExecutions(0, 3, 1, 0), null, 7));
	}

	@Test
	void endKeepsTheRepeatsOfTheEndedExecutionsWhenTheProcessEndsDuringALaterExecution() {
		withALoop.nodeStarted("loop_1", START);
		withALoop.loopHasRounds("loop_1", 2);
		executeWithRepeats("createCI_1", NodeState.DONE, 2);
		withALoop.executionStarted("createCI_1", "loop_1", LATER);
		withALoop.end(RunState.FAILED, END, List.of(ProcessEnded.OF_THE_FULL_RUN), List.of());
		withALoop.write(runs);

		assertThat(nodesAtTheEnd().byAlias()).containsEntry("createCI_1",
				new RunNode(NodeState.FAILED, START, END, null, null, new NodeExecutions(0, 1, 1, 0), null, 2));
	}

	@Test
	void writeHasTheNumbersOfTheRequestsOnlyForTheNodeThatDividedItsList() {
		run.nodeStarted("getTickets_1", START);
		run.nodeEnded("getTickets_1", NodeState.DONE, 200, null, 0, null, LATER);
		run.nodeStarted("createCI_1", START);
		run.nodeEnded("createCI_1", NodeState.FAILED, null, null, 1, new RequestCounts(3, 2, 1), LATER);
		run.nodeStarted("notify_1", START);
		run.nodeEnded("notify_1", NodeState.DONE, null, null, 0, new RequestCounts(0, 0, 0), LATER);
		run.write(runs);

		assertThat(lastNodes().byAlias()).containsEntry("getTickets_1", DONE)
			.containsEntry("createCI_1",
					new RunNode(NodeState.FAILED, START, LATER, null, null, null, null, 1, new NodeRequests(3, 2, 1)))
			.containsEntry("notify_1",
					new RunNode(NodeState.DONE, START, LATER, null, null, null, null, 0, new NodeRequests(0, 0, 0)));
	}

	@Test
	void writeHasTheSumOfTheRequestsOfTheEndedExecutionsWhenTheNodeIsInALoop() {
		withALoop.nodeStarted("loop_1", START);
		withALoop.loopHasRounds("loop_1", 4);
		executeWithRequests("createCI_1", NodeState.FAILED, new RequestCounts(3, 2, 1));
		executeWithRequests("createCI_1", NodeState.DONE, new RequestCounts(0, 0, 0));
		executeWithRequests("createCI_1", NodeState.DONE, new RequestCounts(2, 2, 0));
		executeWithRequests("notify_1", NodeState.DONE, null);
		withALoop.executionStarted("createCI_1", "loop_1", LATER);
		withALoop.write(runs);

		assertThat(nodeOf("createCI_1").requests()).as("the requests during the last round")
			.isEqualTo(new NodeRequests(5, 4, 1));
		assertThat(nodeOf("notify_1").requests()).as("the requests of a node without a divided list").isNull();

		withALoop.executionEnded("createCI_1", "loop_1", NodeState.STOPPED, 0, new RequestCounts(3, 1, 0), LATER);
		withALoop.nodeEnded("loop_1", NodeState.STOPPED, null, null, 0, null, END);
		withALoop.write(runs);

		assertThat(nodeOf("createCI_1")).as("the node after the end of the LOOP")
			.isEqualTo(new RunNode(NodeState.FAILED, START, LATER, null, null, new NodeExecutions(0, 2, 1, 1), null, 0,
					new NodeRequests(8, 5, 1)));
	}

	/** The rounds of a LOOP can send more requests together than an {@code int} can count. */
	@Test
	void writeHasTheCorrectSumWhenTheExecutionsSentVeryManyRequests() {
		withALoop.nodeStarted("loop_1", START);
		withALoop.loopHasRounds("loop_1", 2);
		executeWithRequests("createCI_1", NodeState.DONE, new RequestCounts(2_000_000_000, 2_000_000_000, 0));
		executeWithRequests("createCI_1", NodeState.FAILED, new RequestCounts(2_000_000_000, 0, 2_000_000_000));
		withALoop.write(runs);

		assertThat(nodeOf("createCI_1").requests())
			.isEqualTo(new NodeRequests(4_000_000_000L, 2_000_000_000L, 2_000_000_000L));
	}

	@Test
	void endKeepsTheRequestsOfTheEndedExecutionsWhenTheProcessEndsDuringALaterExecution() {
		withALoop.nodeStarted("loop_1", START);
		withALoop.loopHasRounds("loop_1", 2);
		executeWithRequests("createCI_1", NodeState.DONE, new RequestCounts(3, 3, 0));
		withALoop.roundEnded("loop_1");
		withALoop.executionStarted("createCI_1", "loop_1", LATER);
		withALoop.end(RunState.FAILED, END, List.of(ProcessEnded.OF_THE_FULL_RUN), List.of());
		withALoop.write(runs);

		assertThat(nodesAtTheEnd().byAlias()).containsEntry("createCI_1", new RunNode(NodeState.FAILED, START, END, null,
				null, new NodeExecutions(0, 1, 1, 0), null, 0, new NodeRequests(3, 3, 0)));
	}

	@Test
	void writeHas0RoundsAndNoStartedNodeInTheLoopWhenTheListIsEmpty() {
		withALoop.nodeStarted("loop_1", START);
		withALoop.loopHasRounds("loop_1", 0);
		withALoop.nodeEnded("loop_1", NodeState.DONE, null, null, 0, null, END);
		withALoop.write(runs);

		assertThat(nodeOf("loop_1"))
			.isEqualTo(new RunNode(NodeState.DONE, START, END, null, null, null, new LoopRounds(0, 0)));
		assertThat(nodeOf("createCI_1")).isEqualTo(RunNode.NOT_STARTED);
	}

	@Test
	void endFailsTheOpenLoopAndTheNodeWithARunningExecutionWhenTheProcessEnds() {
		endDuringTheSecondRound();
		withALoop.write(runs);

		assertThat(nodesAtTheEnd().byAlias())
			.containsEntry("loop_1", new RunNode(NodeState.FAILED, START, END, null, null, null, new LoopRounds(3, 1)))
			.containsEntry("createCI_1",
					new RunNode(NodeState.FAILED, START, END, null, null, new NodeExecutions(0, 1, 1, 0), null))
			.containsEntry("notify_1",
					new RunNode(NodeState.DONE, START, LATER, null, null, new NodeExecutions(0, 1, 0, 0), null))
			.containsEntry("sendReport_1", RunNode.NOT_STARTED);
		assertThat(errorsAtTheEnd()).extracting(RunError::code, RunError::alias)
			.containsExactlyInAnyOrder(tuple("process-ended", null), tuple("process-ended", "loop_1"),
					tuple("process-ended", "createCI_1"));
	}

	/** The mistake stopped the LOOP, and a node of another branch is open at the end of the process. */
	@Test
	void endGivesTheMistakeThenTheOpenNodeThenTheAcceptedErrorWhen1NodeHasBothKindsOfErrors() {
		withALoop.nodeStarted("sendReport_1", START);
		withALoop.nodeStarted("loop_1", START);
		withALoop.loopHasRounds("loop_1", 4);
		execute("createCI_1", NodeState.DONE);
		execute("createCI_1", NodeState.FAILED);
		execute("createCI_1", NodeState.FAILED);
		withALoop.nodeEnded("loop_1", NodeState.STOPPED, null, null, 0, null, LATER);
		withALoop.end(RunState.FAILED, END, List.of(anErrorInRound(2, "missing-value")),
				List.of(anErrorInRound(1, "status-code")));
		withALoop.write(runs);

		assertThat(errorsAtTheEnd()).extracting(RunError::code, RunError::alias, RunError::rounds)
			.containsExactly(tuple("missing-value", "createCI_1", List.of(2)),
					tuple("process-ended", "sendReport_1", List.of()), tuple("status-code", "createCI_1", List.of(1)));
	}

	@Test
	void endGivesTheErrorsOfTheProcessWithoutARoundBeforeTheAcceptedErrorWhenTheSameNodeIsOpenInALaterRound() {
		endAfterAnAcceptedError(List.of(ProcessEnded.OF_THE_FULL_RUN), List.of(anErrorInRound(0, "status-code")));

		assertThat(errorsAtTheEnd()).extracting(RunError::code, RunError::alias, RunError::rounds)
			.startsWith(tuple("process-ended", null, List.of()))
			.endsWith(tuple("status-code", "createCI_1", List.of(0)))
			.containsExactlyInAnyOrder(tuple("process-ended", null, List.of()), tuple("process-ended", "loop_1", List.of()),
					tuple("process-ended", "createCI_1", List.of()), tuple("status-code", "createCI_1", List.of(0)));
	}

	/** The open nodes get no error, because the defect possibly ended them. */
	@Test
	void endGivesOnlyTheInternalErrorAndThenTheAcceptedErrorWhenTheFullRunHasADefect() {
		endAfterAnAcceptedError(List.of(new RunError("internal-error", "The engine has a defect.")),
				List.of(anErrorInRound(0, "status-code")));

		assertThat(errorsAtTheEnd()).extracting(RunError::code, RunError::alias, RunError::rounds)
			.containsExactly(tuple("internal-error", null, List.of()), tuple("status-code", "createCI_1", List.of(0)));
	}

	@Test
	void endCutsTheLastAcceptedErrorsWhenTheErrorsOfTheOpenNodesComeToAFullList() {
		endAfterAnAcceptedError(List.of(ProcessEnded.OF_THE_FULL_RUN),
				IntStream.range(0, 99).mapToObj(round -> anErrorInRound(round, "status-code")).toList());

		List<RunError> errors = errorsAtTheEnd();
		assertThat(errors).as("the errors of the run").hasSize(100);
		assertThat(errors.subList(0, 3)).as("the errors of the process").extracting(RunError::code)
			.containsOnly("process-ended");
		assertThat(errors.subList(3, 100)).as("the accepted errors").extracting(RunError::rounds)
			.containsExactlyElementsOf(IntStream.range(0, 97).mapToObj(List::of).toList());
	}

	/** At the end of its process, a node can report later than its run. */
	@Test
	void writeKeepsTheStatesOfTheEndWhenALoopReportsLaterThanItsRun() {
		endDuringTheSecondRound();

		withALoop.executionEnded("createCI_1", "loop_1", NodeState.DONE, 0, null, END);
		execute("notify_1", NodeState.DONE);
		withALoop.roundEnded("loop_1");
		withALoop.nodeEnded("loop_1", NodeState.DONE, null, null, 0, null, END);
		withALoop.write(runs);

		assertThat(nodesAtTheEnd().byAlias())
			.containsEntry("loop_1", new RunNode(NodeState.FAILED, START, END, null, null, null, new LoopRounds(3, 1)))
			.containsEntry("createCI_1",
					new RunNode(NodeState.FAILED, START, END, null, null, new NodeExecutions(0, 1, 1, 0), null))
			.containsEntry("notify_1",
					new RunNode(NodeState.DONE, START, LATER, null, null, new NodeExecutions(0, 1, 0, 0), null));
	}

	@Test
	void isCutOffAtGivesTrue5MinutesBeforeTheEndOfTheLongestDowntimeWhenTheDatabaseGivesNoAnswerAfterTheStart() {
		StartedRun withAnHour = new StartedRun(RUN, START, List.of("getTickets_1"), Duration.ofHours(1));

		assertThat(withAnHour.isCutOffAt(Instant.parse("2030-01-02T02:54:59Z"))).as("after 54 minutes and 59 seconds")
			.isFalse();
		assertThat(withAnHour.isCutOffAt(Instant.parse("2030-01-02T02:55:01Z"))).as("after 55 minutes and 1 second")
			.isTrue();
	}

	@Test
	void isCutOffAtCountsAgainFromTheLastAnswerWhenTheDatabaseAnswersInTheMeantime() {
		StartedRun withAnHour = new StartedRun(RUN, START, List.of("getTickets_1"), Duration.ofHours(1));

		withAnHour.keepUpToDate(Instant.parse("2030-01-02T02:50:00Z"));

		assertThat(withAnHour.isCutOffAt(Instant.parse("2030-01-02T03:44:59Z")))
			.as("54 minutes and 59 seconds after the answer")
			.isFalse();
		assertThat(withAnHour.isCutOffAt(Instant.parse("2030-01-02T03:45:01Z")))
			.as("55 minutes and 1 second after the answer")
			.isTrue();
	}

	private void endDuringTheSecondRound() {
		withALoop.nodeStarted("loop_1", START);
		withALoop.loopHasRounds("loop_1", 3);
		execute("createCI_1", NodeState.DONE);
		execute("notify_1", NodeState.DONE);
		withALoop.roundEnded("loop_1");
		withALoop.executionStarted("createCI_1", "loop_1", LATER);
		withALoop.end(RunState.FAILED, END, List.of(ProcessEnded.OF_THE_FULL_RUN), List.of());
	}

	/** The first execution of the node failed and continued. The LOOP and the second execution are open at the end. */
	private void endAfterAnAcceptedError(List<RunError> errors, List<RunError> acceptedErrors) {
		withALoop.nodeStarted("loop_1", START);
		withALoop.loopHasRounds("loop_1", 200);
		execute("createCI_1", NodeState.FAILED);
		withALoop.roundEnded("loop_1");
		withALoop.executionStarted("createCI_1", "loop_1", LATER);
		withALoop.end(RunState.FAILED, END, errors, acceptedErrors);
		withALoop.write(runs);
	}

	private static RunError anErrorInRound(int round, String code) {
		return new RunError(code, "An error of the test.", "createCI_1", "/draft/nodes/createCI_1", null, null, null, null,
				null, null, null, List.of(), List.of(round));
	}

	private void execute(String alias, NodeState state) {
		withALoop.executionStarted(alias, "loop_1", START);
		withALoop.executionEnded(alias, "loop_1", state, 0, null, LATER);
	}

	private void executeWithRepeats(String alias, NodeState state, int repeats) {
		withALoop.executionStarted(alias, "loop_1", START);
		withALoop.executionEnded(alias, "loop_1", state, repeats, null, LATER);
	}

	private void executeWithRequests(String alias, NodeState state, @Nullable RequestCounts requests) {
		withALoop.executionStarted(alias, "loop_1", START);
		withALoop.executionEnded(alias, "loop_1", state, 0, requests, LATER);
	}

	private RunNode nodeOf(String alias) {
		return lastNodes().byAlias().get(alias);
	}

	private ChangedNodes nodesAtTheEnd() {
		ArgumentCaptor<ChangedNodes> nodes = ArgumentCaptor.forClass(ChangedNodes.class);
		verify(runs).end(eq(RUN), eq(RunState.FAILED), eq(START), eq(END), nodes.capture(), any());
		return nodes.getValue();
	}

	private List<RunError> errorsAtTheEnd() {
		ArgumentCaptor<List<RunError>> errors = ArgumentCaptor.captor();
		verify(runs).end(eq(RUN), eq(RunState.FAILED), eq(START), eq(END), any(), errors.capture());
		return errors.getValue();
	}

	private ChangedNodes lastNodes() {
		ArgumentCaptor<ChangedNodes> nodes = ArgumentCaptor.forClass(ChangedNodes.class);
		verify(runs, atLeastOnce()).keepRunning(eq(RUN), eq(START), nodes.capture());
		return nodes.getValue();
	}

}
