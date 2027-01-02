package io.opencelium.core.dispatch.job;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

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
import io.opencelium.core.workflow.OpenPlace;
import io.opencelium.core.workflow.WorkflowForStart;
import io.opencelium.core.workflow.WorkflowRevision;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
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
			List.of(), List.of(), Map.of(), List.of(), new RunSettings("Europe/Berlin", 86_400, false));

	private static final WorkflowForStart WORKFLOW_WITH_1_CONNECTOR = new WorkflowForStart(
			new WorkflowRevision("w4", "Sync", 1), "anna",
			List.of(new ConnectorUse("large", "getTickets_1", "/draft/nodes/getTickets_1/connector", null)), List.of(),
			List.of(), Map.of(), List.of(), new RunSettings("Europe/Berlin", 86_400, false));

	private static final WorkflowForStart WORKFLOW_WITH_A_GLOBAL_VARIABLE = new WorkflowForStart(
			new WorkflowRevision("w2", "Chat", 1), "anna",
			List.of(new ConnectorUse("large", "getTickets_1", "/draft/nodes/getTickets_1/connector", null)),
			List.of(new GlobalVariableReference("team", "getTickets_1", "/draft/nodes/getTickets_1/request/header/X-Team")),
			List.of(), Map.of(), List.of(), new RunSettings("Europe/Berlin", 86_400, false));

	private static final OpenPlace OPEN_SCRIPT = new OpenPlace("script_1", "/draft/nodes/script_1", "jump",
			"A workflow has no jump.",
			"Build the same order with an IF or a LOOP. Then remove this script node.");

	private static final OpenPlace OPEN_NAME = new OpenPlace("createCI_1",
			"/draft/nodes/createCI_1/request/body/Name", "other", "Core has no rule for this part.",
			"Enter this part again.");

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

	@Test
	void checkNamesTheItemAndTheGlobalVariableAtTheNodeWhenAConnectorHasAGlobalVariableThatItsOwnerCannotUse() {
		given(connectors.findForRun(any(), anyCollection(), anyInt()))
			.willReturn(Map.of("large", new RunConnector.GlobalVariableNotUsable("endpoint", "deskHost"), "other",
					new RunConnector.NotUsable()));

		List<RunError> errors = checks.check(WORKFLOW).errors();

		assertThat(errors).extracting(RunError::code, RunError::alias, RunError::path, RunError::missing)
			.containsExactly(
					tuple("global-variable-not-usable", "getTickets_1", "/draft/nodes/getTickets_1/connector", List.of()),
					tuple("connector-not-usable", "createCI_1", "/draft/nodes/createCI_1/connector", List.of()));
		assertThat(errors.getFirst().message()).contains("endpoint", "deskHost");
	}

	@ParameterizedTest
	@CsvSource(nullValues = "none", textBlock = """
			endpoint, none,     endpoint
			none,     deskHost, deskHost
			""")
	void checkGivesTheMessageWithTheNameThatExistsWhenTheItemOrTheGlobalVariableHasNoName(@Nullable String item,
			@Nullable String name, String expected) {
		given(connectors.findForRun(any(), anyCollection(), anyInt()))
			.willReturn(Map.of("large", new RunConnector.GlobalVariableNotUsable(item, name)));

		List<RunError> errors = checks.check(WORKFLOW_WITH_1_CONNECTOR).errors();

		assertThat(errors).extracting(RunError::code, RunError::alias)
			.containsExactly(tuple("global-variable-not-usable", "getTickets_1"));
		assertThat(errors.getFirst().message()).contains(expected).doesNotContain("null");
	}

	/** The item names of all errors together have 10,000 characters or less, so that a run record has space for them. */
	@Test
	void checkGivesEachErrorWithinTheLimitOfTheItemNamesWhenConnectorsWithLongItemNamesAreNotUsable() {
		String item = "é".repeat(3_000);
		RunConnector notUsable = new RunConnector.GlobalVariableNotUsable(item, "deskHost");
		given(connectors.findForRun(any(), anyCollection(), anyInt()))
			.willReturn(Map.of("connector-1", notUsable, "connector-2", notUsable, "connector-3", notUsable,
					"connector-4", notUsable, "connector-5", new RunConnector.ValuesMissing(List.of(item))));

		List<RunError> errors = checks.check(workflowWith5Connectors()).errors();

		assertThat(errors).extracting(RunError::code)
			.containsExactly("global-variable-not-usable", "global-variable-not-usable", "global-variable-not-usable",
					"global-variable-not-usable", "values-missing");
		assertThat(errors.subList(0, 4)).extracting(RunError::message)
			.allSatisfy(message -> assertThat(message).contains("deskHost"));
		assertThat(errors.subList(0, 3)).extracting(RunError::message)
			.as("the first 9,000 characters").allSatisfy(message -> assertThat(message).contains(item));
		assertThat(errors.get(3).message()).as("the message above the limit").doesNotContain("é");
		assertThat(errors.get(4).missing()).as("the item names above the limit").isEmpty();
	}

	@Test
	void checkNamesEachOpenPlaceWithItsCauseAndItsRepairWhenTheWorkflowHas2() {
		theConnectorHas(1);

		List<RunError> errors = checks.check(withOpenPlaces(WORKFLOW_WITH_1_CONNECTOR, OPEN_SCRIPT, OPEN_NAME))
			.errors();

		assertThat(errors)
			.extracting(RunError::code, RunError::alias, RunError::path, RunError::cause, RunError::message,
					RunError::repair)
			.containsExactlyInAnyOrder(
					tuple("stop-script", "script_1", "/draft/nodes/script_1", "jump", "A workflow has no jump.",
							"Build the same order with an IF or a LOOP. Then remove this script node."),
					tuple("stop-script", "createCI_1", "/draft/nodes/createCI_1/request/body/Name", "other",
							"Core has no rule for this part.", "Enter this part again."));
	}

	@Test
	void checkGivesTheOpenPlacesAfterTheErrorsOfTheOtherChecksWhenTheRunHasBoth() {
		given(owner.locked()).willReturn(true);
		given(connectors.findForRun(any(), anyCollection(), anyInt()))
			.willReturn(Map.of("large", new RunConnector.NotUsable()));
		given(globalVariables.findForRun(any(), any(), anyCollection(), anyLong()))
			.willReturn(Map.of("team", new RunGlobalVariable.NotUsable()));

		List<RunError> errors = checks.check(withOpenPlaces(WORKFLOW_WITH_A_GLOBAL_VARIABLE, OPEN_SCRIPT, OPEN_NAME))
			.errors();

		assertThat(errors).extracting(RunError::code)
			.containsExactly("owner-locked", "connector-not-usable", "global-variable-not-usable", "stop-script",
					"stop-script");
	}

	@Test
	void checkGivesOnlyTheOpenPlaceWhenTheDataIsAboveTheLimitToo() {
		given(connectors.findForRun(any(), anyCollection(), anyInt()))
			.willReturn(Map.of("large", new RunConnector.AboveLimit()));

		assertThat(checks.check(withOpenPlaces(WORKFLOW_WITH_1_CONNECTOR, OPEN_SCRIPT)).errors())
			.extracting(RunError::code)
			.containsExactly("stop-script");
	}

	@Test
	void checkGives100ErrorsWithTheOpenPlacesLastWhenTheOtherErrorsAndTheOpenPlacesAreMoreThan100() {
		given(connectors.findForRun(any(), anyCollection(), anyInt()))
			.willReturn(Map.of("large", new RunConnector.NotUsable()));

		List<RunError> with99Others = checks.check(withOpenPlaces(workflowWithOneConnectorIn(99), OPEN_SCRIPT, OPEN_NAME))
			.errors();
		List<RunError> with100Others = checks.check(withOpenPlaces(workflowWithOneConnectorIn(100), OPEN_SCRIPT))
			.errors();

		assertThat(with99Others).extracting(RunError::code).as("2 open places after 99 other errors")
			.hasSize(100)
			.endsWith("connector-not-usable", "stop-script");
		assertThat(with100Others).extracting(RunError::code).as("1 open place after 100 other errors")
			.hasSize(100)
			.containsOnly("connector-not-usable");
	}

	private static WorkflowForStart workflowWith5Connectors() {
		List<ConnectorUse> uses = IntStream.rangeClosed(1, 5)
			.mapToObj(number -> new ConnectorUse("connector-" + number, "getTickets_" + number,
					"/draft/nodes/getTickets_" + number + "/connector", null))
			.toList();
		return new WorkflowForStart(new WorkflowRevision("w3", "Sync", 1), "anna", uses, List.of(), List.of(), Map.of(),
				List.of(), new RunSettings("Europe/Berlin", 86_400, false));
	}

	private static WorkflowForStart withOpenPlaces(WorkflowForStart workflow, OpenPlace... openPlaces) {
		return new WorkflowForStart(workflow.workflow(), workflow.ownerId(), workflow.connectors(),
				workflow.globalVariables(), List.of(openPlaces), workflow.nodes(), workflow.order(), workflow.settings());
	}

	private static WorkflowForStart workflowWithOneConnectorIn(int nodes) {
		List<ConnectorUse> uses = IntStream.rangeClosed(1, nodes)
			.mapToObj(number -> new ConnectorUse("large", "getTickets_" + number,
					"/draft/nodes/getTickets_" + number + "/connector", null))
			.toList();
		return new WorkflowForStart(new WorkflowRevision("w5", "Sync", 1), "anna", uses, List.of(), List.of(), Map.of(),
				List.of(), new RunSettings("Europe/Berlin", 86_400, false));
	}

	/** The connector counts in the state of the start, as the real connectors count it. */
	private void theConnectorHas(int megabytes) {
		String text = "x".repeat(MEGABYTE);
		Map<String, String> values = IntStream.range(0, megabytes)
			.boxed()
			.collect(Collectors.toMap(number -> "text-" + number, _ -> text));
		RunConnector.Usable connector = new RunConnector.Usable(
				new ConnectorData(List.of(), List.of(), values, Set.of(), 30, true, null, null, List.of(), Map.of()),
				Map.of(), Map.of(), Map.of(), null);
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
