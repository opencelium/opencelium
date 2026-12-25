package io.opencelium.core.dispatch;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.opencelium.common.transport.RunSettings;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.authz.RunOwner;
import io.opencelium.core.connector.runs.RunConnector;
import io.opencelium.core.connector.runs.RunConnectors;
import io.opencelium.core.monitoring.RunError;
import io.opencelium.core.workflow.ConnectorUse;
import io.opencelium.core.workflow.WorkflowForStart;
import io.opencelium.core.workflow.WorkflowRevision;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

/**
 * A run whose connectors have more data than its limit fails. The user can do nothing about the size before the other
 * reasons are gone, so the run shows the size only when it has no other reason.
 */
class RunChecksTest {

	private static final WorkflowForStart WORKFLOW = new WorkflowForStart(new WorkflowRevision("w1", "Sync", 1), "anna",
			List.of(new ConnectorUse("large", "getTickets_1", "/draft/nodes/getTickets_1/connector", null),
					new ConnectorUse("other", "createCI_1", "/draft/nodes/createCI_1/connector", null)),
			Map.of(), List.of(), new RunSettings("Europe/Berlin", 86_400, false));

	private final ResourceAccess access = mock(ResourceAccess.class);

	private final RunConnectors connectors = mock(RunConnectors.class);

	private final RunOwner owner = mock(RunOwner.class);

	private final RunChecks checks = new RunChecks(access, connectors);

	@BeforeEach
	void theOwnerIsNotLocked() {
		given(access.readRunOwner("anna")).willReturn(owner);
	}

	@Test
	void checkGivesOneErrorWithoutANodeWhenTheDataIsAboveTheLimit() {
		given(connectors.findForRun(any(), anyCollection(), anyInt()))
			.willReturn(Map.of("large", new RunConnector.AboveLimit(), "other", new RunConnector.AboveLimit()));

		assertThat(checks.check(WORKFLOW).errors()).containsExactly(
				new RunError("job-message-too-large", "The data of the run is too large. The limit is 100 MB."));
	}

	@Test
	void checkGivesOnlyTheOtherReasonsWhenTheDataIsAboveTheLimitToo() {
		given(owner.locked()).willReturn(true);
		given(connectors.findForRun(any(), anyCollection(), anyInt()))
			.willReturn(Map.of("large", new RunConnector.AboveLimit(), "other", new RunConnector.NotUsable()));

		assertThat(checks.check(WORKFLOW).errors()).extracting(RunError::code)
			.containsExactly("owner-locked", "connector-not-usable");
	}

}
