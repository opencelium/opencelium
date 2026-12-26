package io.opencelium.core.monitoring;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.dao.DataAccessResourceFailureException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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

	private final RunRepository runs = Mockito.mock(RunRepository.class);

	private final StartedRun run = new StartedRun(RUN, START, List.of("getTickets_1", "createCI_1", "notify_1"));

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

		run.nodeEnded("getTickets_1", NodeState.DONE, 200, null, LATER);
		run.write(runs);

		assertThat(lastNodes())
			.isEqualTo(new ChangedNodes(Map.of("getTickets_1", DONE, "createCI_1", OPEN), false));
	}

	/** A write that names many nodes 1 by 1 is slow in the database. The names are short, so only their number counts. */
	@Test
	void writeReplacesAllNodesWhenManyNodesChanged() {
		List<String> aliases = IntStream.range(0, 1_000).mapToObj(number -> "node_" + number).toList();
		StartedRun large = new StartedRun(RUN, START, aliases);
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
		StartedRun longNames = new StartedRun(RUN, START, aliases);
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
		run.end(RunState.COMPLETED, LATER, List.of());

		assertThat(run.write(runs)).as("the ended run is complete").isTrue();
		verify(runs, times(1)).keepRunning(any(), any(), any());
		verifyNoMoreInteractions(runs);
	}

	private ChangedNodes lastNodes() {
		ArgumentCaptor<ChangedNodes> nodes = ArgumentCaptor.forClass(ChangedNodes.class);
		verify(runs, atLeastOnce()).keepRunning(eq(RUN), eq(START), nodes.capture());
		return nodes.getValue();
	}

}
