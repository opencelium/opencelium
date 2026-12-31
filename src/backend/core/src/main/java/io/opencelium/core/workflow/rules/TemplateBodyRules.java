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

	private static final FieldTable FIELDS = FieldTable.of(necessary(WorkflowRules.NAME, WorkflowRules::name),
			optional(WorkflowRules.DESCRIPTION, WorkflowRules::description), necessary(WORKFLOW, ValueRules::anyText),
			optional(CONNECTORS, ValueRules.object(TemplateBodyRules::placeNames)));

	private TemplateBodyRules() {
	}

	public static CheckResult examine(WorkflowBody body) {
		Findings findings = new Findings(_ -> false, Set.of());
		FIELDS.examine(JsonPart.of(body), findings);
		return findings.toResult(List.of());
	}

	/// Only for a body without an error of [#examine].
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
