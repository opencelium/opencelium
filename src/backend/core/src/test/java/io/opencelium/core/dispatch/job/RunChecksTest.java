package io.opencelium.core.dispatch.job;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.opencelium.common.transport.ConnectorData;
import io.opencelium.common.transport.GlobalVariableData;
import io.opencelium.common.transport.RunSettings;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.authz.RunOwner;
import io.opencelium.core.connector.runs.RunConnector;
import io.opencelium.core.connector.runs.RunConnectors;
import io.opencelium.core.connector.runs.RunGatheringFixture;
import io.opencelium.core.monitoring.RunError;
import io.opencelium.core.variables.runs.RunGlobalVariable;
import io.opencelium.core.variables.runs.RunGlobalVariables;
import io.opencelium.core.workflow.ConnectorUse;
import io.opencelium.core.workflow.GlobalVariableReference;
import io.opencelium.core.workflow.WorkflowForStart;
import io.opencelium.core.workflow.WorkflowRevision;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.mock;

/**
 * A run whose connectors and global variables together have more data than its limit fails. The user can do nothing about
 * the size before the other reasons are gone, so the run shows the size only when it has no other reason.
 */
class RunChecksTest {

	private static final WorkflowForStart WORKFLOW = new WorkflowForStart(new WorkflowRevision("w1", "Sync", 1), "anna",
			List.of(new ConnectorUse("large", "getTickets_1", "/draft/nodes/getTickets_1/connector", null),
					new ConnectorUse("other", "createCI_1", "/draft/nodes/createCI_1/connector", null)),
			List.of(), Map.of(), List.of(), new RunSettings("Europe/Berlin", 86_400, false));

	private static final WorkflowForStart WORKFLOW_WITH_A_GLOBAL_VARIABLE = new WorkflowForStart(
			new WorkflowRevision("w2", "Chat", 1), "anna",
			List.of(new ConnectorUse("large", "getTickets_1", "/draft/nodes/getTickets_1/connector", null)),
			List.of(new GlobalVariableReference("team", "getTickets_1", "/draft/nodes/getTickets_1/request/header/X-Team")),
			Map.of(), List.of(), new RunSettings("Europe/Berlin", 86_400, false));

	private static final int MEGABYTE = 1024 * 1024;

	private final ResourceAccess access = mock(ResourceAccess.class);

	private final RunConnectors connectors = mock(RunConnectors.class);

	private final RunOwner owner = mock(RunOwner.class);

	private final RunGlobalVariables globalVariables = mock(RunGlobalVariables.class);

	private final RunChecks checks = new RunChecks(access, connectors, globalVariables);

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

	/** 60 MB of a connector and 50 MB of a global variable are each below the limit of 100 MB. */
	@Test
	void checkGivesOneErrorOnlyWhenTheConnectorsAndTheGlobalVariablesTogetherAreAboveTheLimit() {
		theGlobalVariableHas50Megabytes();

		theConnectorHas(1);
		assertThat(checks.check(WORKFLOW_WITH_A_GLOBAL_VARIABLE).errors()).as("51 MB together").isEmpty();

		theConnectorHas(60);
		assertThat(checks.check(WORKFLOW_WITH_A_GLOBAL_VARIABLE).errors()).as("110 MB together").containsExactly(
				new RunError("job-message-too-large", "The data of the run is too large. The limit is 100 MB."));
	}

	@Test
	void checkGivesOnlyTheGlobalVariableThatIsNotUsableWhenTheConnectorsAreAboveTheLimit() {
		given(connectors.findForRun(any(), anyCollection(), anyInt()))
			.willReturn(Map.of("large", new RunConnector.AboveLimit()));
		given(globalVariables.findForRun(any(), any(), anyCollection(), anyLong()))
			.willReturn(Map.of("team", new RunGlobalVariable.NotUsable()));

		assertThat(checks.check(WORKFLOW_WITH_A_GLOBAL_VARIABLE).errors()).extracting(RunError::code)
			.containsExactly("global-variable-not-usable");
	}

	/** The connector counts in the state of the start, as the real connectors count it. */
	private void theConnectorHas(int megabytes) {
		String text = "x".repeat(MEGABYTE);
		Map<String, String> values = IntStream.range(0, megabytes)
			.boxed()
			.collect(Collectors.toMap(number -> "text-" + number, _ -> text));
		RunConnector.Usable connector = new RunConnector.Usable(
				new ConnectorData(List.of(), List.of(), values, Set.of(), 30, true, null, Map.of()), Map.of(), Map.of(),
				Map.of(), null);
		willAnswer(call -> Map.of("large", RunGatheringFixture.countedResultOf(call.getArgument(0), connector)))
			.given(connectors)
			.findForRun(any(), anyCollection(), anyInt());
	}

	/** The run gets the global variable only when 50 MB are still free. Its value here is short. */
	private void theGlobalVariableHas50Megabytes() {
		given(globalVariables.findForRun(any(), any(), anyCollection(), anyLong())).willAnswer(call -> Map.of("team",
				call.<Long>getArgument(3) < 50L * MEGABYTE ? new RunGlobalVariable.AboveLimit()
						: new RunGlobalVariable.Usable(new GlobalVariableData("Support", null, Set.of()), null)));
	}

}
