package io.opencelium.core.workflow.rules;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import io.opencelium.common.workflow.Alias;
import io.opencelium.core.workflow.shared.WorkflowBody;

import static io.opencelium.core.workflow.rules.FieldTable.Field.necessary;
import static io.opencelium.core.workflow.rules.FieldTable.Field.optional;

public final class TemplateBodyRules {

	public static final String WORKFLOW = "workflow";

	public static final String CONNECTORS = "connectors";

	public static final String ACCEPT_WARNINGS = "acceptWarnings";

	/// A place without a chosen name gets this text and the lowest free number.
	public static final String PLACE_NAME_WITHOUT_A_CHOICE = "connector_";

	static final FieldTable NAMES = FieldTable.of(necessary(WorkflowRules.NAME, WorkflowRules::name),
			optional(WorkflowRules.DESCRIPTION, WorkflowRules::description));

	private static final FieldTable FIELDS = NAMES.with(necessary(WORKFLOW, ValueRules::anyText),
			optional(CONNECTORS, ValueRules.object(TemplateBodyRules::placeNames)));

	private static final FieldTable DOWNLOAD_FIELDS = FIELDS
		.with(optional(ACCEPT_WARNINGS, ValueRules::truthValue));

	/// [PlaceConnectors] examines the field `connectors` of a use.
	private static final FieldTable USE_FIELDS = NAMES.with(optional(CONNECTORS, WorkflowRules::ignored));

	private static final FieldTable CHANGE_FIELDS = FieldTable.of(optional(WorkflowRules.NAME, WorkflowRules::name),
			optional(WorkflowRules.DESCRIPTION, WorkflowRules::description));

	private TemplateBodyRules() {
	}

	public static CheckResult examine(WorkflowBody body) {
		return errorsOf(FIELDS, body);
	}

	public static CheckResult examineDownload(WorkflowBody body) {
		return errorsOf(DOWNLOAD_FIELDS, body);
	}

	public static CheckResult examineUse(WorkflowBody body) {
		return errorsOf(USE_FIELDS, body);
	}

	public static CheckResult examineChange(WorkflowBody body) {
		return errorsOf(CHANGE_FIELDS, body);
	}

	private static CheckResult errorsOf(FieldTable fields, WorkflowBody body) {
		Findings findings = new Findings(_ -> false, Set.of());
		fields.examine(JsonPart.of(body), findings);
		return findings.toResult(List.of());
	}

	/// Only for a body without an error of [#examine] or [#examineDownload].
	public static CheckResult examineConnectors(WorkflowBody body, Set<String> connectorsOfTheWorkflow) {
		Findings findings = new Findings(_ -> false, Set.of());
		JsonPart.of(body)
			.at(CONNECTORS)
			.children()
			.filter(connector -> !connectorsOfTheWorkflow.contains(String.valueOf(connector.step())))
			.forEach(connector -> findings.add(connector, CheckCode.UNKNOWN_CONNECTOR));
		return findings.toResult(List.of());
	}

	private static void placeNames(JsonPart connectors, Findings errors) {
		Set<String> names = new HashSet<>();
		connectors.children().forEach(connector -> ValueRules.text(connector, errors).ifPresent(name -> {
			if (!Alias.hasIdForm(name)) {
				errors.add(connector, CheckCode.INVALID_PLACE_NAME);
			}
			else if (!names.add(name)) {
				errors.add(connector, CheckCode.PLACE_REPEATED);
			}
		}));
	}

}
