package io.opencelium.core.monitoring.record;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.dao.DataAccessResourceFailureException;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.monitoring.NodeState;
import io.opencelium.core.monitoring.RunError;
import io.opencelium.core.monitoring.RunNode;
import io.opencelium.core.monitoring.RunState;
import io.opencelium.core.monitoring.RunView;
import io.opencelium.core.monitoring.StopRequest;
import io.opencelium.core.monitoring.record.RunDocument.StoredNode;
import io.opencelium.core.monitoring.record.RunDocument.StoredStop;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.tenant.TenantRunnerFixture;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.workflow.WorkflowLookup;
import io.opencelium.core.workflow.WorkflowRevision;
import io.opencelium.execution.engine.SavedRunAnswer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

class RunServiceCalculatedEndTest {

	private static final String RUN = "00000000000000000000000000000001";

	private static final TenantId ACME = TenantId.of("acme");

	private static final UserPrincipal READER = new UserPrincipal("user-1", ACME, "session-1", Set.of());

	private static final Instant LAST_SIGN_OF_LIFE = Instant.parse("2030-01-02T02:00:00Z");

	private static final Instant END_OF_THE_LONGEST_DOWNTIME = Instant.parse("2030-01-03T02:00:00Z");

	private static final RunNode DONE = new RunNode(NodeState.DONE, LAST_SIGN_OF_LIFE, LAST_SIGN_OF_LIFE, 200, null);

	private static final RunNode OPEN = new RunNode(NodeState.RUNNING, LAST_SIGN_OF_LIFE, null, null, null);

	private static final StopRequest STOP = new StopRequest("alice", LAST_SIGN_OF_LIFE);

	/** Each conditional write changes the run record. */
	private final RunRepository database = mock(RunRepository.class,
			call -> call.getMethod().getReturnType() == boolean.class ? true : Mockito.RETURNS_DEFAULTS.answer(call));

	private final WorkflowLookup workflows = mock(WorkflowLookup.class);

	private final MutableClock clock = new MutableClock(LAST_SIGN_OF_LIFE);

	private final StoredRunService service = new StoredRunService(database, new OpenRuns(), workflows,
			new CurrentTenant(), clock, Optional::empty);

	/**
	 * A database that does not answer is no damaged run record. So the search for the workflows with an open run fails then,
	 * and its caller gives no turn with a result that is possibly wrong.
	 */
	@Test
	void findWorkflowsWithAnOpenRunThrowsTheFailureWhenTheDatabaseGivesNoRunRecord() {
		given(database.findWithACalculatedEnd(any())).willReturn(List.of(RUN));
		given(database.findById(RUN)).willThrow(new DataAccessResourceFailureException("The database does not answer."));

		assertThatExceptionOfType(DataAccessResourceFailureException.class)
			.isThrownBy(service::findWorkflowsWithAnOpenRun);
	}

	@Test
	void readGivesRunningAndThenTheSameStoppedWhenTheDowntimeOfARunWithAStopGetsLongerThan5Minutes() {
		keep(Map.of("stop", StoredStop.of(STOP)));

		clock.set(Instant.parse("2030-01-02T02:04:59Z"));
		assertThat(read()).as("the run before the end of the 5 minutes")
			.returns(RunState.RUNNING, RunView::state)
			.returns(null, RunView::endedAt);

		clock.set(Instant.parse("2030-01-02T02:05:01Z"));
		RunView stopped = read();
		assertThat(stopped).as("the run after 5 minutes")
			.returns(RunState.STOPPED, RunView::state)
			.returns(STOP, RunView::stop);
		assertThat(stopped.endedAt()).as("the end of the run").isNotNull();
		assertThat(stopped.nodes()).as("the nodes").containsEntry("getTickets_1", DONE);
		assertThat(stopped.nodes().get("createCI_1").state()).as("the open node").isEqualTo(NodeState.FAILED);
		assertThat(stopped.errors()).extracting(RunError::alias, RunError::code)
			.containsExactly(tuple("createCI_1", "process-ended"));

		clock.set(Instant.parse("2030-01-04T02:00:00Z"));
		assertThat(read()).as("the run after its longest downtime").isEqualTo(stopped);
	}

	@Test
	void answerForASavedRunGivesContinueWhenTheLongestDowntimeIsNotOver() {
		keep(Map.of());
		clock.set(Instant.parse("2030-01-03T01:59:59Z"));

		assertThat(answerForTheSavedRun()).contains(new SavedRunAnswer.Continue());
	}

	@Test
	void answerForASavedRunGivesTheEndWithDowntimeTooLongWhenTheLongestDowntimeIsOver() {
		keep(Map.of());
		clock.set(Instant.parse("2030-01-03T02:00:01Z"));

		assertEndsWithDowntimeTooLong(answerForTheSavedRun());
	}

	/** A database can lose its newest run records, for example after a return to a backup, and get them again. */
	@Test
	void answerForASavedRunGivesDeleteOnlyAfterTheEndOfTheLongestDowntimeWhenTheRunRecordIsMissing() {
		given(database.findById(RUN)).willReturn(Optional.empty());

		clock.set(Instant.parse("2030-01-03T01:59:59Z"));
		assertThat(answerForTheSavedRun()).as("the answer before the end of the 24 hours").isEmpty();

		clock.set(Instant.parse("2030-01-03T02:00:01Z"));
		assertThat(answerForTheSavedRun()).as("the answer after 24 hours").contains(new SavedRunAnswer.Delete());
	}

	/** An older version of core wrote the run record. */
	@Test
	void readAndTheAnswerForASavedRunGiveDowntimeTooLongAfter6MinutesWhenTheRunRecordHasNoEndOfTheLongestDowntime() {
		Map<String, Object> withoutTheEnd = new HashMap<>();
		withoutTheEnd.put(RunDocument.LONGEST_DOWNTIME_END, null);
		keep(withoutTheEnd);

		clock.set(Instant.parse("2030-01-02T02:05:59Z"));
		assertThat(read().state()).as("the state before the end of the 6 minutes").isEqualTo(RunState.RUNNING);

		clock.set(Instant.parse("2030-01-02T02:06:00Z"));
		RunView failed = read();
		assertThat(failed.state()).as("the state after 6 minutes").isEqualTo(RunState.FAILED);
		assertThat(failed.errors()).extracting(RunError::alias, RunError::code)
			.containsExactlyInAnyOrder(tuple(null, "downtime-too-long"), tuple("createCI_1", "process-ended"));
		assertEndsWithDowntimeTooLong(answerForTheSavedRun());
	}

	/** The stop comes first, because the run is stopped since the first minutes of its downtime. */
	@Test
	void answerForASavedRunGivesTheEndStoppedWhenARunWithAStopHasALongerDowntimeThanTheLongestOne() {
		keep(Map.of("stop", StoredStop.of(STOP)));
		clock.set(Instant.parse("2030-01-03T02:00:01Z"));

		assertThat(answerForTheSavedRun()).contains(new SavedRunAnswer.End(RunEndState.STOPPED, List.of()));
	}

	private void keep(Map<String, Object> moreFields) {
		Map<String, Object> fields = new HashMap<>(Map.of("_id", RUN, "tenantId", ACME.value(), "workflowKey", "w-1",
				"workflowName", "Sync tickets", "workflowRevision", 1L, "startedByKind", "user", "startedByUsername",
				"alice", "state", "running"));
		fields.put("requestedAt", LAST_SIGN_OF_LIFE);
		fields.put("startBefore", LAST_SIGN_OF_LIFE.plusSeconds(3600));
		fields.put("turnAt", LAST_SIGN_OF_LIFE);
		fields.put("startedAt", LAST_SIGN_OF_LIFE);
		fields.put("signOfLife", LAST_SIGN_OF_LIFE);
		fields.put(RunDocument.LONGEST_DOWNTIME_END, END_OF_THE_LONGEST_DOWNTIME);
		fields.put("nodes", Map.of("getTickets_1", StoredNode.of(DONE), "createCI_1", StoredNode.of(OPEN)));
		fields.putAll(moreFields);
		given(database.findById(RUN)).willReturn(Optional.of(StoredRunFixture.storedRun(fields)));
		given(workflows.findForRead(READER, "w-1"))
			.willReturn(Optional.of(new WorkflowRevision("w-1", "Sync tickets", 1)));
	}

	private static void assertEndsWithDowntimeTooLong(Optional<SavedRunAnswer> answer) {
		assertThat(answer).as("the answer for the saved run")
			.get()
			.isInstanceOfSatisfying(SavedRunAnswer.End.class, end -> {
				assertThat(end.state()).isEqualTo(RunEndState.FAILED);
				assertThat(end.errors()).extracting(ReportedError::alias, ReportedError::code)
					.containsExactly(tuple(null, "downtime-too-long"));
			});
	}

	private RunView read() {
		return service.read(READER, RUN).orElseThrow();
	}

	private Optional<SavedRunAnswer> answerForTheSavedRun() {
		AtomicReference<Optional<SavedRunAnswer>> answer = new AtomicReference<>();
		TenantRunnerFixture.inTheCloudMode()
			.run(ACME, () -> answer.set(service.answerForASavedRun(RUN, 1, END_OF_THE_LONGEST_DOWNTIME, null)));
		return answer.get();
	}

}
