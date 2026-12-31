package io.opencelium.core.workflow.rules;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

import io.opencelium.core.workflow.shared.WorkflowBody;

public final class PlaceConnectors {

	private PlaceConnectors() {
	}

	/// Only the errors of the field `connectors` of the body: another incorrect field gives no error here.
	public static CheckResult examine(WorkflowBody body, Set<String> places,
			UnaryOperator<Set<String>> usableConnectors) {
		Findings findings = new Findings(_ -> false, Set.of());
		JsonPart fields = JsonPart.of(body);
		JsonPart connectors = fields.at(TemplateBodyRules.CONNECTORS);
		if (fields.has(TemplateBodyRules.CONNECTORS) && !connectors.isObject()) {
			findings.add(connectors, CheckCode.WRONG_TYPE);
			return findings.toResult(List.of());
		}
		places.stream()
			.filter(place -> !connectors.has(place))
			.forEach(place -> findings.add(connectors.at(place), CheckCode.PLACE_WITHOUT_CONNECTOR));
		List<JsonPart> keys = new ArrayList<>();
		connectors.children().forEach(connector -> {
			if (!places.contains(connector.step())) {
				findings.add(connector, CheckCode.UNKNOWN_PLACE);
			}
			else if (ValueRules.text(connector, findings).isPresent()) {
				keys.add(connector);
			}
		});
		Set<String> usable = usableConnectors
			.apply(keys.stream().map(key -> (String) key.value()).collect(Collectors.toSet()));
		keys.stream()
			.filter(key -> !usable.contains(key.value()))
			.forEach(key -> findings.add(key, CheckCode.CONNECTOR_NOT_USABLE));
		return findings.toResult(List.of());
	}

}
