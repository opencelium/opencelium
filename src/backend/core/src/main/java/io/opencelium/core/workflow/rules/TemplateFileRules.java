package io.opencelium.core.workflow.rules;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.common.workflow.Alias;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.execution.script.ScriptEngine;

import static io.opencelium.core.workflow.rules.FieldTable.Field.necessary;

public final class TemplateFileRules {

	public static final String FORMAT = "format";

	public static final String INVOKER = "invoker";

	public static final int KNOWN_FORMAT = 1;

	/// Also the largest size of the file that the converter of an old template file makes.
	public static final int MAX_BYTES = 10 * 1024 * 1024;

	private static final FieldTable PLACE = FieldTable.of(necessary(INVOKER, TemplateFileRules::invokerName));

	private static final FieldTable FIELDS = TemplateBodyRules.NAMES.with(necessary(FORMAT, WorkflowRules::ignored),
			necessary(TemplateBodyRules.CONNECTORS, ValueRules.object(TemplateFileRules::places)),
			necessary(WorkflowRules.DRAFT, ValueRules.object(WorkflowRules::ignored)));

	private TemplateFileRules() {
	}

	/// Only for a file with the known `format`: a later form of the file can have other fields.
	public static CheckResult examine(WorkflowBody file, Optional<ScriptEngine> scriptEngine) {
		Findings findings = new Findings(_ -> false, Set.of());
		JsonPart fields = JsonPart.of(file);
		FIELDS.examine(fields, findings);
		placesOfTheNodes(fields, findings);
		JsonPart draft = fields.at(WorkflowRules.DRAFT);
		List<String> globalVariables = draft.isObject() ? TemplateDraftRules.examine(draft, scriptEngine, findings)
				: List.of();
		return TemplateDraftRules.withoutWarnings(findings, globalVariables);
	}

	/// For the converter of an old template file, which leaves out each name that an upload refuses.
	public static boolean isInvokerName(String name) {
		Findings findings = new Findings(_ -> false, Set.of());
		invokerName(JsonPart.of(new WorkflowBody(Map.of(INVOKER, name))).at(INVOKER), findings);
		return findings.toResult(List.of()).errors().isEmpty();
	}

	private static void places(JsonPart places, Findings errors) {
		places.children().forEach(place -> {
			if (!Alias.hasIdForm((String) place.step())) {
				errors.add(place, CheckCode.INVALID_PLACE_NAME);
			}
			ValueRules.object(PLACE::examine).accept(place, errors);
		});
	}

	private static void invokerName(JsonPart invoker, Findings errors) {
		if (invoker.value() != null) {
			ValueRules.nameWithin(InvokerFormat.NAME_MIN_LENGTH, InvokerFormat.NAME_MAX_LENGTH)
				.accept(invoker, errors);
		}
	}

	/// Without places or nodes to compare, each node or each place would only repeat that error.
	private static void placesOfTheNodes(JsonPart file, Findings errors) {
		JsonPart places = file.at(TemplateBodyRules.CONNECTORS);
		JsonPart draft = file.at(WorkflowRules.DRAFT);
		if (!places.isObject() || !draft.at(WorkflowRules.NODES).isObject()) {
			return;
		}
		Set<Object> named = new HashSet<>();
		ConnectorRules.connectorsOf(draft).forEach(connector -> {
			String place = (String) connector.value();
			named.add(place);
			if (!places.has(place)) {
				errors.add(connector, CheckCode.UNKNOWN_PLACE);
			}
		});
		places.children()
			.filter(place -> !named.contains(place.step()))
			.forEach(place -> errors.add(place, CheckCode.PLACE_WITHOUT_NODE));
	}

}
