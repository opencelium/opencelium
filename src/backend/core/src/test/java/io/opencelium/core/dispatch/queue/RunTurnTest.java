package io.opencelium.core.dispatch.queue;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.common.transport.JobMessageTransport;
import io.opencelium.core.dispatch.job.RunJob;
import io.opencelium.core.dispatch.job.RunJobs;
import io.opencelium.core.monitoring.RunAtItsTurn;
import io.opencelium.core.monitoring.RunError;
import io.opencelium.core.monitoring.RunService;
import io.opencelium.core.monitoring.StartedBy;
import io.opencelium.core.monitoring.TurnDecision;
import io.opencelium.core.monitoring.WaitingRun;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.workflow.WorkflowRevision;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;

/**
 * The turn of 1 run.
 * <ul>
 * <li>A run without an error gives the transport its job message. A run that does not get a turn gives it nothing.</li>
 * <li>A defect of core, and a fault of the JVM such as a full memory, fail the run with {@code internal-error}. The start of
 * the run already has its response, so only the run record can show the error. The error has an error ID, and the
 * application log has the same ID with the class of the cause. Neither of them shows the text of the cause, which can hold
 * a value of the workflow.</li>
 * <li>A run whose workflow does not exist any more is failed with {@code workflow-not-found}. This is no internal error, so
 * it has no error ID.</li>
 * <li>The database can fail at the start of the turn and at the write of the error. Such a failure does not come out of the
 * turn. The application log is then the only place that shows it, so the log has its class. After a failed write of the
 * error, the log also has the class of the first cause.</li>
 * <li>The queue tries a turn again that the database did not take. The log has 1 line for the first such failure of a tenant,
 * also when another tenant gets its turns in the meantime. The next line comes only for a failure after a turn without
 * one.</li>
 * <li>After each of these, the next run gets its turn as usual.</li>
 * </ul>
 */
@ExtendWith(OutputCaptureExtension.class)
class RunTurnTest {

	private static final String RUN = "00000000000000000000000000000001";

	private static final String NEXT_RUN = "00000000000000000000000000000002";

	/** The text of each cause, which can hold a value of a workflow. */
	private static final String TEXT = "text-" + UUID.randomUUID();

	private final SecondStartRule rule = mock(SecondStartRule.class);

	private final RunService runs = mock(RunService.class);

	private final RunJobs jobs = mock(RunJobs.class);

	private final FailingTransport transport = new FailingTransport();

	/** The errors that the run record of each failed run gets. */
	private final Map<String, List<RunError>> failed = new HashMap<>();

	private final CurrentTenant currentTenant = mock(CurrentTenant.class);

	private final RunTurn turn = new RunTurn(rule, runs, jobs, transport, currentTenant);

	@BeforeEach
	void givePerDefaultEachRunItsTurnAndItsJobMessage() {
		given(currentTenant.get()).willReturn(TenantId.of("acme"));
		given(rule.giveTurn(any()))
			.willAnswer(call -> new TurnDecision.Given(aRun(call.<WaitingRun>getArgument(0).run())));
		willAnswer(call -> {
			failed.put(call.getArgument(0), List.copyOf(call.<List<RunError>>getArgument(1)));
			return null;
		}).given(runs).failAtTheTurn(anyString(), anyList());
		givenAJobMessageOf(RUN);
		givenAJobMessageOf(NEXT_RUN);
	}

	@Test
	void giveGivesTheTransportTheJobMessageWhenTheRunHasNoError() {
		turn.give(aWaiting(RUN));

		assertThat(transport.jobMessages).containsExactly("job message of " + RUN);
		assertThat(failed).as("the failed runs").isEmpty();
	}

	@Test
	void giveGivesTheTransportTheJobMessageWhenTheRunOfAScheduleHasNoSender() {
		RunAtItsTurn ofASchedule = new RunAtItsTurn(RUN, "w-1", null,
				StartedBy.schedule("7c20e1", "Each night", Instant.parse("2030-01-02T01:30:00Z")),
				Instant.parse("2030-01-02T03:00:00Z"));
		given(rule.giveTurn(aWaiting(RUN))).willReturn(new TurnDecision.Given(ofASchedule));
		given(jobs.make(ofASchedule)).willReturn(aJobMessageOf(RUN));

		turn.give(aWaiting(RUN));

		assertThat(transport.jobMessages).containsExactly("job message of " + RUN);
		assertThat(failed).as("the failed runs").isEmpty();
	}

	@Test
	void giveGivesTheTransportTheJobMessageWhenTheRunOfAWebhookHasNoSender() {
		RunAtItsTurn ofAWebhook = new RunAtItsTurn(RUN, "w-1", null, StartedBy.webhook("7c20e1", "Ticket system"),
				Instant.parse("2030-01-02T03:00:00Z"));
		given(rule.giveTurn(aWaiting(RUN))).willReturn(new TurnDecision.Given(ofAWebhook));
		given(jobs.make(ofAWebhook)).willReturn(aJobMessageOf(RUN));

		turn.give(aWaiting(RUN));

		assertThat(transport.jobMessages).containsExactly("job message of " + RUN);
		assertThat(failed).as("the failed runs").isEmpty();
	}

	/** Another core instance gave the run its turn, or an OpenCelium user stopped it. */
	@Test
	void giveGivesTheTransportNothingWhenTheRunDoesNotGetItsTurn() {
		given(rule.giveTurn(aWaiting(RUN))).willReturn(new TurnDecision.NotWaiting());

		turn.give(aWaiting(RUN));

		assertThat(transport.jobMessages).as("the job messages").isEmpty();
		assertThat(failed).as("the failed runs").isEmpty();
	}

	@Test
	void giveFailsTheRunWithWorkflowNotFoundAndTheNextRunGoesOnWhenTheWorkflowDoesNotExist() {
		given(jobs.make(aRun(RUN))).willReturn(new RunJob.WithoutAWorkflow());

		turn.give(aWaiting(RUN));
		turn.give(aWaiting(NEXT_RUN));

		assertThat(failed).as("the failed runs").containsOnlyKeys(RUN);
		assertThat(failed.get(RUN)).as("the errors of the run").singleElement().satisfies(error -> {
			assertThat(error.code()).isEqualTo("workflow-not-found");
			assertThat(error.alias()).as("the alias of an error for the full run").isNull();
			assertThat(error.message()).isNotBlank();
			assertThat(error.errorId()).as("the error ID").isNull();
		});
		assertThat(transport.jobMessages).as("the job messages").containsExactly("job message of " + NEXT_RUN);
	}

	/** The database gives no answer to the write of the turn. */
	@Test
	void giveGivesTheTransportNothingAndTheNextRunGoesOnWhenTheDatabaseFailsAtTheStartOfTheTurn(CapturedOutput output) {
		given(rule.giveTurn(aWaiting(RUN))).willThrow(new DataAccessResourceFailureException(TEXT));

		turn.give(aWaiting(RUN));
		turn.give(aWaiting(NEXT_RUN));

		assertThat(transport.jobMessages).as("the job messages").containsExactly("job message of " + NEXT_RUN);
		assertThat(output.getAll()).as("the application log")
			.contains(DataAccessResourceFailureException.class.getName())
			.doesNotContain(TEXT);
	}

	/** The examination has a defect, and then the database gives no answer to the write of the error. */
	@Test
	void giveGivesTheTransportNothingAndTheNextRunGoesOnWhenTheDatabaseFailsAtTheWriteOfTheError(
			CapturedOutput output) {
		given(jobs.make(aRun(RUN))).willThrow(new IllegalStateException(TEXT));
		willThrow(new DataAccessResourceFailureException(TEXT)).given(runs).failAtTheTurn(eq(RUN), anyList());

		turn.give(aWaiting(RUN));
		turn.give(aWaiting(NEXT_RUN));

		assertThat(transport.jobMessages).as("the job messages").containsExactly("job message of " + NEXT_RUN);
		assertThat(output.getAll()).as("the application log")
			.contains(IllegalStateException.class.getName(), DataAccessResourceFailureException.class.getName())
			.doesNotContain(TEXT);
	}

	/** RUN is a run of ACME, and NEXT_RUN is one of GLOBEX. The third turn of RUN has no failure. */
	@Test
	void giveWritesALineOnlyForTheFirstFailureOfTheTenantWhenAnotherTenantGetsATurnInTheMeantime(CapturedOutput output) {
		var failure = new DataAccessResourceFailureException(TEXT);
		given(rule.giveTurn(aWaiting(RUN))).willThrow(failure, failure)
			.willReturn(new TurnDecision.Given(aRun(RUN)))
			.willThrow(failure);

		giveAs("acme", RUN);
		giveAs("globex", NEXT_RUN);
		giveAs("acme", RUN);
		assertThat(linesOfATurnWithoutAResult(output)).as("the lines after 2 failures").isEqualTo(1);

		giveAs("acme", RUN);
		giveAs("acme", RUN);
		assertThat(linesOfATurnWithoutAResult(output)).as("the lines after a turn without a failure and 1 more failure")
			.isEqualTo(2);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("faults")
	void giveFailsTheRunWithInternalErrorAndTheNextRunGoesOnWhenTheExaminationHasAFault(Supplier<Throwable> fault,
			CapturedOutput output) {
		given(jobs.make(aRun(RUN))).willAnswer(_ -> {
			throw fault.get();
		});

		turn.give(aWaiting(RUN));
		turn.give(aWaiting(NEXT_RUN));

		assertOnlyAnInternalErrorOf(RUN, fault, output);
		assertThat(transport.jobMessages).as("the job messages").containsExactly("job message of " + NEXT_RUN);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("faults")
	void giveFailsTheRunWithInternalErrorAndTheNextRunGoesOnWhenTheTransportHasAFault(Supplier<Throwable> fault,
			CapturedOutput output) {
		transport.fault = fault;
		turn.give(aWaiting(RUN));
		transport.fault = null;
		turn.give(aWaiting(NEXT_RUN));

		assertOnlyAnInternalErrorOf(RUN, fault, output);
		assertThat(transport.jobMessages).as("the job messages").containsExactly("job message of " + NEXT_RUN);
	}

	static Stream<Named<Supplier<Throwable>>> faults() {
		return Stream.of(Named.of("a defect", () -> new IllegalStateException(TEXT)),
				Named.of("a full memory", () -> new OutOfMemoryError(TEXT)));
	}

	/** The run is the only failed one, with 1 error for the full run. The log names the error ID and the class of the cause. */
	private void assertOnlyAnInternalErrorOf(String run, Supplier<Throwable> fault, CapturedOutput output) {
		assertThat(failed).as("the failed runs").containsOnlyKeys(run);
		assertThat(failed.get(run)).as("the errors of the run").singleElement().satisfies(error -> {
			assertThat(error.code()).isEqualTo("internal-error");
			assertThat(error.alias()).as("the alias of an error for the full run").isNull();
			assertThat(error.message()).isNotBlank().doesNotContain(TEXT);
			assertThat(error.errorId()).as("the error ID").isNotBlank();
			assertThat(output.getAll()).as("the application log")
				.contains(error.errorId(), fault.get().getClass().getName())
				.doesNotContain(TEXT);
		});
	}

	private void giveAs(String tenant, String run) {
		given(currentTenant.get()).willReturn(TenantId.of(tenant));
		turn.give(aWaiting(run));
	}

	private static long linesOfATurnWithoutAResult(CapturedOutput output) {
		return output.getAll().lines().filter(line -> line.contains("The run " + RUN + " got no turn.")).count();
	}

	private void givenAJobMessageOf(String run) {
		given(jobs.make(aRun(run))).willReturn(aJobMessageOf(run));
	}

	private static RunJob aJobMessageOf(String run) {
		return new RunJob.Ready(new WorkflowRevision("w-1", "Sync tickets", 2),
				("job message of " + run).getBytes(StandardCharsets.US_ASCII));
	}

	private static WaitingRun aWaiting(String run) {
		return new WaitingRun(run, "w-1");
	}

	private static RunAtItsTurn aRun(String run) {
		return new RunAtItsTurn(run, "w-1", "user-1", StartedBy.user("alice"), Instant.parse("2030-01-02T03:00:00Z"));
	}

	/** Keeps the job messages that it gets, or fails with the fault that a test sets. */
	private static final class FailingTransport implements JobMessageTransport {

		private final List<String> jobMessages = new ArrayList<>();

		private Supplier<Throwable> fault;

		@Override
		public void send(byte[] jobMessage) {
			if (fault != null) {
				switch (fault.get()) {
					case RuntimeException defect -> throw defect;
					case Error faultOfTheJvm -> throw faultOfTheJvm;
					case Throwable other -> throw new IllegalArgumentException("The transport throws no such fault.", other);
				}
			}
			jobMessages.add(new String(jobMessage, StandardCharsets.US_ASCII));
		}

		@Override
		public void stop(String run) {
			throw new UnsupportedOperationException("A turn stops no run.");
		}

		@Override
		public void confirmEnd(String run) {
			throw new UnsupportedOperationException("A turn confirms no end of a run.");
		}

	}

}
