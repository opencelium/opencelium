package io.opencelium.core.workflow.rules;

import java.util.Set;
import java.util.function.UnaryOperator;

import io.opencelium.core.workflow.shared.WorkflowBody;

public final class PlaceConnectors {

	private PlaceConnectors() {
	}

	/// Only the errors of the field `connectors` of the body: another incorrect field gives no error here.
	public static CheckResult examine(WorkflowBody body, Set<String> places,
			UnaryOperator<Set<String>> usableConnectors) {
		throw new UnsupportedOperationException();
	}

}
