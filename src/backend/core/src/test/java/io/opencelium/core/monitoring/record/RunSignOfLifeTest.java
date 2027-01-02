package io.opencelium.core.monitoring.record;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.dao.DataAccessResourceFailureException;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.monitoring.NodeState;
import io.opencelium.core.monitoring.RunError;
import io.opencelium.core.monitoring.RunNode;
import io.opencelium.core.monitoring.RunState;
import io.opencelium.core.monitoring.RunView;
import io.opencelium.core.monitoring.record.RunDocument.StoredError;
import io.opencelium.core.monitoring.record.RunDocument.StoredNode;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.tenant.TenantRunnerFixture;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.workflow.WorkflowLookup;
import io.opencelium.core.workflow.WorkflowRevision;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The process of a run writes a sign of life into the run record while the run is open.
 * <ul>
 * <li>A read shows an open run as {@code running} until the end of its longest downtime. Then the run is failed, and this
 * end does not change. A run record of an older version of core has no such end: its limit is 6 minutes.</li>
 * <li>Each node that was open is failed too, with an error of its own. Each other node stays as it is. A run has 100 errors
 * or less.</li>
 * <li>A run that ended keeps its state and its errors.</li>
 * <li>The process finds its open runs that are cut off from their run records: each one whose run record took no write until
 * 5 minutes before the end of the longest downtime, and each one whose run record has an end already. So a lost database
 * cuts off each run of its tenant, and a run whose own writes fail cuts off only itself. A run that waits is not one of
 * them.</li>
 * </ul>
 */
class RunSignOfLifeTest {

	private static final String RUN = "00000000000000000000000000000001";

	private static final TenantId ACME = TenantId.of("acme");

	private static final TenantId GLOBEX = TenantId.of("globex");

	private static final UserPrincipal READER = new UserPrincipal("user-1", ACME, "session-1", Set.of());

	private static final Instant START = Instant.parse("2030-01-02T01:00:00Z");

	private static final Instant LAST_SIGN_OF_LIFE = Instant.parse("2030-01-02T02:00:00Z");

	private static final Duration LONGEST_DOWNTIME = Duration.ofHours(24);

	private static final Instant END_OF_THE_LONGEST_DOWNTIME = Instant.parse("2030-01-03T02:00:00Z");

	private static final StoredNode DONE = aNode("done", START, START, 200);

	private static final StoredNode OPEN = aNode("running", START, null, null);

	private static final StoredNode STOPPED = aNode("stopped", START, START, null);

	private static final StoredNode NOT_STARTED = aNode("not-started", null, null, null);

	private static final RunError STATUS_CODE = new RunError("status-code", "The external system gave an error.");

	private final MutableClock clock = new MutableClock(LAST_SIGN_OF_LIFE);

	private final RunRepository stored = mock(RunRepository.class);

	private final WorkflowLookup workflows = mock(WorkflowLookup.class);

	private final StoredRunService service = new StoredRunService(stored, null, workflows, null, clock,
			Optional::empty);

	private final TenantRunner tenantRunner = TenantRunnerFixture.inTheCloudMode();

	private final OpenRuns openRuns = new OpenRuns();

	/** The tenants whose database does not answer. */
	private final Set<TenantId> lost = ConcurrentHashMap.newKeySet();

	/** The run ID of each run whose run record has an end, so it refuses each write. */
	private final Set<String> ended = ConcurrentHashMap.newKeySet();

	/** The runs whose writes fail, although the database takes each other write. */
	private final Set<String> notWritable = ConcurrentHashMap.newKeySet();

	private final RunRepository databases = mock(RunRepository.class, this::answerOfTheDatabase);

	private final EngineReports reports = new EngineReports(databases, openRuns, tenantRunner, clock,
			RunSignOfLifeTest::onTheThreadOfTheReport, _ -> {
			});

	private final StoredOpenRunRecords records = new StoredOpenRunRecords(reports, openRuns, databases,
			new CurrentTenant());

	/** The end of the run is the last time at which the process wrote the run record. */
	@Test
	void readGivesRunningAndThenTheSameDowntimeTooLongWhenTheLongestDowntimeEnds() {
		keepWithALongestDowntime(Map.of("getTickets_1", DONE));

		clock.set(Instant.parse("2030-01-03T01:59:59.999Z"));
		assertThat(read()).as("the run before the end of the 24 hours")
			.returns(RunState.RUNNING, RunView::state)
			.returns(null, RunView::endedAt)
			.returns(List.of(), RunView::errors);

		clock.set(Instant.parse("2030-01-03T02:00:01Z"));
		RunView failed = read();
		assertThat(failed.state()).as("the state after 24 hours").isEqualTo(RunState.FAILED);
		assertThat(failed.endedAt()).as("the end of the run").isEqualTo(LAST_SIGN_OF_LIFE);
		assertThat(failed.nodes()).as("the nodes").isEqualTo(Map.of("getTickets_1", DONE.toNode()));
		assertThat(failed.errors()).singleElement().satisfies(error -> {
			assertThat(error.code()).isEqualTo("downtime-too-long");
			assertThat(error.alias()).as("the alias of the error of the full run").isNull();
			assertThat(error.message()).isNotBlank();
		});

		clock.set(Instant.parse("2030-01-05T02:00:00Z"));
		assertThat(read()).as("the run 2 days later").isEqualTo(failed);
	}

	@Test
	void readFailsOnlyTheOpenNodeWithProcessEndedWhenTheLongestDowntimeEnded() {
		Map<String, StoredNode> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", DONE);
		nodes.put("createCI_1", OPEN);
		nodes.put("notify_1", NOT_STARTED);
		keepWithALongestDowntime(nodes);
		clock.set(Instant.parse("2030-01-03T02:00:01Z"));

		RunView failed = read();

		assertThat(failed.nodes()).as("the nodes")
			.containsEntry("getTickets_1", DONE.toNode())
			.containsEntry("createCI_1", new RunNode(NodeState.FAILED, START, LAST_SIGN_OF_LIFE, null, null))
			.containsEntry("notify_1", NOT_STARTED.toNode());
		assertThat(failed.errors()).extracting(RunError::alias, RunError::path, RunError::code)
			.containsExactlyInAnyOrder(tuple(null, null, "downtime-too-long"),
					tuple("createCI_1", "/draft/nodes/createCI_1", "process-ended"));
	}

	/**
	 * An older version of core wrote the run record, so it has no end of the longest downtime. The run started 1 hour before
	 * its last sign of life, so its start does not count.
	 */
	@Test
	void readGivesRunningAndThenTheSameDowntimeTooLongAfter6MinutesWhenTheRunRecordHasNoEndOfTheLongestDowntime() {
		keep("running", null, Map.of("getTickets_1", DONE), List.of());

		clock.set(Instant.parse("2030-01-02T02:05:59.999Z"));
		assertThat(read()).as("the run before the end of the 6 minutes")
			.returns(RunState.RUNNING, RunView::state)
			.returns(null, RunView::endedAt)
			.returns(List.of(), RunView::errors);

		clock.set(Instant.parse("2030-01-02T02:06:00Z"));
		RunView failed = read();
		assertThat(failed.state()).as("the state after 6 minutes").isEqualTo(RunState.FAILED);
		assertThat(failed.endedAt()).as("the end of the run").isNotNull();
		assertThat(failed.errors()).singleElement().satisfies(error -> {
			assertThat(error.code()).isEqualTo("downtime-too-long");
			assertThat(error.alias()).as("the alias of the error of the full run").isNull();
			assertThat(error.message()).isNotBlank();
		});

		clock.set(Instant.parse("2030-01-04T02:00:00Z"));
		assertThat(read()).as("the run 2 days later").isEqualTo(failed);
	}

	/** An older version of core wrote the run record without a sign of life. The run started at 01:00:00. */
	@Test
	void readCountsThe6MinutesFromTheStartWhenTheRunHasNoSignOfLife() {
		keep("running", null, null, Map.of("getTickets_1", DONE), List.of());

		clock.set(Instant.parse("2030-01-02T01:05:59.999Z"));
		assertThat(read()).as("the run before the end of the 6 minutes").returns(RunState.RUNNING, RunView::state);

		clock.set(Instant.parse("2030-01-02T01:06:00Z"));
		RunView failed = read();
		assertThat(failed.state()).as("the state after 6 minutes").isEqualTo(RunState.FAILED);
		assertThat(failed.errors()).extracting(RunError::code).containsExactly("downtime-too-long");
	}

	/** The aliases of the open nodes are names of fields of a run record. */
	@Test
	void readFailsOnlyTheOpenNodesWithAnErrorForEachOneWhenTheProcessOfTheRunIsLost() {
		Map<String, StoredNode> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", DONE);
		nodes.put("state", OPEN);
		nodes.put("nodes", OPEN);
		nodes.put("if_1", STOPPED);
		nodes.put("notify_1", NOT_STARTED);
		keep("running", null, nodes, List.of());
		clock.set(Instant.parse("2030-01-02T02:06:00Z"));

		RunView failed = read();

		assertThat(failed.nodes().keySet()).as("the nodes in the sequence of the workflow")
			.containsExactlyElementsOf(nodes.keySet());
		assertThat(List.of(failed.nodes().get("state"), failed.nodes().get("nodes"))).as("the nodes that were open")
			.allSatisfy(node -> {
				assertThat(node.state()).isEqualTo(NodeState.FAILED);
				assertThat(node.startedAt()).isEqualTo(START);
				assertThat(node.endedAt()).isNotNull();
			});
		assertThat(failed.nodes()).as("the other nodes")
			.containsEntry("getTickets_1", DONE.toNode())
			.containsEntry("if_1", STOPPED.toNode())
			.containsEntry("notify_1", NOT_STARTED.toNode());
		assertThat(failed.errors()).extracting(RunError::alias, RunError::path, RunError::code)
			.containsExactlyInAnyOrder(tuple(null, null, "downtime-too-long"),
					tuple("state", "/draft/nodes/state", "process-ended"),
					tuple("nodes", "/draft/nodes/nodes", "process-ended"));
		assertThat(failed.errors()).filteredOn(error -> error.alias() != null)
			.extracting(RunError::message)
			.as("the messages of the nodes, whose requests the external system possibly got")
			.allSatisfy(message -> assertThat(message).contains("external system", "possibly"));
	}

	@Test
	void readGives100ErrorsAndFailsEachOpenNodeWhenTheProcessIsLostWith150OpenNodes() {
		Map<String, StoredNode> nodes = new LinkedHashMap<>();
		IntStream.range(0, 150).forEach(number -> nodes.put("if_" + number, OPEN));
		keep("running", null, nodes, List.of());
		clock.set(Instant.parse("2030-01-02T02:06:00Z"));

		RunView failed = read();

		assertThat(failed.nodes().values()).as("the nodes").hasSize(150)
			.allSatisfy(node -> assertThat(node.state()).isEqualTo(NodeState.FAILED));
		assertThat(failed.errors()).as("the errors")
			.hasSize(100)
			.filteredOn(error -> error.alias() == null)
			.as("the errors of the full run")
			.singleElement()
			.returns("downtime-too-long", RunError::code);
		assertThat(failed.errors()).filteredOn(error -> error.alias() != null)
			.as("the errors of the nodes")
			.allSatisfy(error -> assertThat(error.code()).isEqualTo("process-ended"));
	}

	@Test
	void readChangesOnlyTheOpenRunWhenTheLastSignOfLifeOfEachRunIsOld() {
		Instant end = Instant.parse("2030-01-02T02:00:01Z");
		clock.set(Instant.parse("2030-01-02T03:00:00Z"));

		keep("completed", end, Map.of("getTickets_1", DONE), List.of());
		assertThat(read()).as("the completed run")
			.returns(RunState.COMPLETED, RunView::state)
			.returns(end, RunView::endedAt)
			.returns(List.of(), RunView::errors);
		keep("failed", end, Map.of("getTickets_1", DONE), List.of(StoredError.of(STATUS_CODE)));
		assertThat(read()).as("the failed run")
			.returns(RunState.FAILED, RunView::state)
			.returns(end, RunView::endedAt)
			.returns(List.of(STATUS_CODE), RunView::errors);
		keep("stopped", end, Map.of("getTickets_1", DONE), List.of());
		assertThat(read()).as("the stopped run")
			.returns(RunState.STOPPED, RunView::state)
			.returns(end, RunView::endedAt)
			.returns(List.of(), RunView::errors);

		keep("running", null, Map.of("getTickets_1", DONE), List.of());
		assertThat(read()).as("the open run").returns(RunState.FAILED, RunView::state);
	}

	/** The watch asks each tenant for its writes in each round, and only the database of ACME gives no answer. */
	@Test
	void findCutOffRunsGivesOnlyTheRunOfTheTenantWhenItsDatabaseTookNoWriteUntil5MinutesBeforeTheEndOfTheDowntime() {
		startARun("acme-run", ACME);
		startARun("globex-run", GLOBEX);
		runARound();
		lost.add(ACME);

		clock.set(Instant.parse("2030-01-03T01:54:59Z"));
		runARound();
		assertThat(records.findCutOffRuns()).as("the runs before the last 5 minutes").isEmpty();

		clock.set(Instant.parse("2030-01-03T01:55:01Z"));
		runARound();
		assertThat(records.findCutOffRuns()).as("the runs in the last 5 minutes").containsExactly("acme-run");

		lost.clear();
		runARound();
		assertThat(records.findCutOffRuns()).as("the runs after the next answer").isEmpty();
	}

	/**
	 * Core writes no run record while a tenant has no open run. So the last write of the tenant is 1 hour old when its next
	 * run starts, and this hour is no loss of the database.
	 */
	@Test
	void findCutOffRunsCountsFromTheStartOfTheRunWhenTheTenantHadNoOpenRunForAnHour() {
		startARun("earlier-run", ACME);
		runARound();
		reports.runEnded(new RunEndReport("earlier-run", RunEndState.COMPLETED, List.of(), List.of()));
		clock.set(Instant.parse("2030-01-02T03:00:00Z"));
		lost.add(ACME);

		startARun("later-run", ACME);
		runARound();
		assertThat(records.findCutOffRuns()).as("the runs at the start").isEmpty();

		clock.set(Instant.parse("2030-01-03T02:54:59Z"));
		runARound();
		assertThat(records.findCutOffRuns()).as("the runs before the last 5 minutes").isEmpty();

		clock.set(Instant.parse("2030-01-03T02:55:01Z"));
		runARound();
		assertThat(records.findCutOffRuns()).as("the runs in the last 5 minutes").containsExactly("later-run");
	}

	/**
	 * The machine slept between 2 rounds of the watch. The database answers, but the run is failed since the end of its longest
	 * downtime, so its run record refuses each write. The database accepts the write of a second run of the
	 * tenant after the jump. So the age of the last write of the tenant does not show the first run.
	 */
	@Test
	void findCutOffRunsGivesOnlyTheRunWhoseRunRecordRefusesAWriteWhenTheClockJumpedAndTheDatabaseAnswers() {
		startARun("acme-run", ACME);
		runARound();
		assertThat(records.findCutOffRuns()).as("the runs before the jump").isEmpty();

		clock.set(Instant.parse("2030-01-03T02:01:00Z"));
		ended.add("acme-run");
		startARun("later-run", ACME);
		runARound();
		assertThat(records.findCutOffRuns()).as("the runs after the jump").containsExactly("acme-run");

		runARound();
		assertThat(records.findCutOffRuns()).as("the runs in the next round").containsExactly("acme-run");
	}

	/**
	 * The database answers, but each write of 1 run fails. The other run of the same tenant started at the same time, and it
	 * must not end because of it.
	 */
	@Test
	void findCutOffRunsGivesOnlyTheRunWhoseOwnWritesFailWhenTheDatabaseTakesTheWritesOfTheOtherRun() {
		startARun("acme-run", ACME);
		startARun("other-run", ACME);
		runARound();
		notWritable.add("acme-run");

		clock.set(Instant.parse("2030-01-03T01:54:59Z"));
		runARound();
		assertThat(records.findCutOffRuns()).as("the runs before the last 5 minutes").isEmpty();

		clock.set(Instant.parse("2030-01-03T01:55:01Z"));
		runARound();
		assertThat(records.findCutOffRuns()).as("the runs in the last 5 minutes").containsExactly("acme-run");

		notWritable.clear();
		runARound();
		assertThat(records.findCutOffRuns()).as("the runs after the next successful write").isEmpty();
	}

	/** The run waits for the engine. Its wait of 25 hours is no loss of the database, which answers each read. */
	@Test
	void findCutOffRunsGivesNothingWhenTheOnlyRunWaitsForItsStartFor25Hours() {
		openRuns.add("waiting-run", ACME, LONGEST_DOWNTIME, null);

		for (int hour = 1; hour <= 25; hour++) {
			clock.set(LAST_SIGN_OF_LIFE.plus(Duration.ofHours(hour)));
			runARound();
			assertThat(records.findCutOffRuns()).as("the runs after %d hours", hour).isEmpty();
		}
	}

	private static StoredNode aNode(String state, Instant startedAt, Instant endedAt, Integer statusCode) {
		return StoredNode.of(new RunNode(NodeState.of(state).orElseThrow(), startedAt, endedAt, statusCode, null));
	}

	/** The database holds the open run with its last sign of life at 02:00:00 and the end of its longest downtime. */
	private void keepWithALongestDowntime(Map<String, StoredNode> nodes) {
		keep("running", LAST_SIGN_OF_LIFE, END_OF_THE_LONGEST_DOWNTIME, null, nodes, List.of());
	}

	/** The database holds the run with its last sign of life at 02:00:00, as an older version of core wrote it. */
	private void keep(String state, Instant endedAt, Map<String, StoredNode> nodes, List<StoredError> errors) {
		keep(state, LAST_SIGN_OF_LIFE, endedAt, nodes, errors);
	}

	private void keep(String state, Instant signOfLife, Instant endedAt, Map<String, StoredNode> nodes,
			List<StoredError> errors) {
		keep(state, signOfLife, null, endedAt, nodes, errors);
	}

	private void keep(String state, Instant signOfLife, Instant longestDowntimeEnd, Instant endedAt,
			Map<String, StoredNode> nodes, List<StoredError> errors) {
		Map<String, Object> fields = new HashMap<>(Map.of("_id", RUN, "tenantId", ACME.value(), "workflowKey", "w-1",
				"workflowName", "Sync tickets", "workflowRevision", 1L, "startedByKind", "user", "startedByUsername",
				"alice", "state", state));
		fields.put("requestedAt", START);
		fields.put("startBefore", START.plusSeconds(3600));
		fields.put("startedAt", START);
		fields.put("signOfLife", signOfLife);
		fields.put(RunDocument.LONGEST_DOWNTIME_END, longestDowntimeEnd);
		fields.put("endedAt", endedAt);
		fields.put("nodes", nodes);
		fields.put("errors", errors);
		when(stored.findById(RUN)).thenReturn(Optional.of(StoredRunFixture.storedRun(fields)));
		when(workflows.findForRead(READER, "w-1"))
			.thenReturn(Optional.of(new WorkflowRevision("w-1", "Sync tickets", 1)));
	}

	private RunView read() {
		return service.read(READER, RUN).orElseThrow();
	}

	private void startARun(String run, TenantId tenant) {
		openRuns.add(run, tenant, LONGEST_DOWNTIME, null);
		reports.runStarted(run, List.of("getTickets_1"));
	}

	/** The work of the watch in 1 round. A failure ends only the work of its tenant. */
	private void runARound() {
		for (TenantId tenant : records.tenants()) {
			try {
				tenantRunner.run(tenant, records::writeStatesAndFindStops);
			}
			catch (DataAccessResourceFailureException noAnswer) {
				assertThat(lost).as("the tenants without an answer").contains(tenant);
			}
		}
	}

	/**
	 * While the database of the tenant answers, no run has a stop, and each write of a run record without an end is
	 * successful, except for a run whose writes fail. The run ID is the first argument of each write.
	 */
	private Object answerOfTheDatabase(InvocationOnMock call) throws Throwable {
		if (lost.contains(new CurrentTenant().get())) {
			throw new DataAccessResourceFailureException("The database does not answer.");
		}
		if (call.getMethod().getReturnType() != boolean.class) {
			return Mockito.RETURNS_DEFAULTS.answer(call);
		}
		String run = call.getArgument(0);
		if (notWritable.contains(run)) {
			throw new DataAccessResourceFailureException("The database does not take the write.");
		}
		return !ended.contains(run);
	}

	/** So each write that a report asks for ended when the report returns. */
	private static Thread onTheThreadOfTheReport(Runnable write) {
		return new Thread(write) {

			@Override
			public void start() {
				run();
			}

		};
	}

}
