package io.opencelium.core.dispatch.job;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import io.opencelium.common.transport.RunSettings;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.dispatch.startdata.WaitingStartData;
import io.opencelium.core.monitoring.RunAtItsTurn;
import io.opencelium.core.monitoring.StartedBy;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.workflow.WorkflowForStart;
import io.opencelium.core.workflow.WorkflowRevision;
import io.opencelium.core.workflow.WorkflowsForRuns;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

class RunJobsTest {

	private static final WorkflowForStart WORKFLOW = new WorkflowForStart(new WorkflowRevision("w1", "Sync", 1), "anna",
			List.of(), List.of(), List.of(), Map.of(), List.of(), new RunSettings("Europe/Berlin", 86_400));

	private static final RunAtItsTurn RUN = new RunAtItsTurn("00000000000000000000000000000001", "w1", "anna",
			StartedBy.user("anna"), Instant.parse("2030-01-02T03:00:00Z"));

	private final WorkflowsForRuns workflows = mock(WorkflowsForRuns.class);

	private final ResourceAccess access = mock(ResourceAccess.class);

	private final RunChecks checks = mock(RunChecks.class);

	private final SettingReader settings = mock(SettingReader.class);

	private final RunJobMessages jobMessages = mock(RunJobMessages.class);

	private final RunJobs jobs = new RunJobs(workflows, access, checks, settings, mock(WaitingStartData.class),
			jobMessages);

	/// The run has its place of core already, and no later step selects another engine for it.
	@Test
	void makeGivesTheJobMessageWhenAnAdminSetsTheBrokerHostAfterTheRunGotItsPlace() {
		RunCheckResult withoutAnError = new RunCheckResult(List.of(), Map.of(), Map.of(), null);
		given(workflows.findLastVersion("w1")).willReturn(Optional.of(WORKFLOW));
		given(checks.check(WORKFLOW)).willReturn(withoutAnError);
		given(jobMessages.make(RUN, WORKFLOW, withoutAnError, null)).willReturn(new byte[] { 1, 2, 3 });
		given(settings.integer("runs.max-job-message-size-mb")).willReturn(15);
		given(settings.host("broker.host")).willReturn(Optional.of("rabbit.internal"));

		assertThat(jobs.make(RUN)).as("the job of the run")
			.isInstanceOfSatisfying(RunJob.Ready.class,
					ready -> assertThat(ready.jobMessage()).as("the job message").containsExactly(1, 2, 3));
	}

}
