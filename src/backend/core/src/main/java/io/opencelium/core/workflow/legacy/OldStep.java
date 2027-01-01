package io.opencelium.core.workflow.legacy;

import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

/// 1 method, IF or LOOP of an old template file. `connectorId` and `invoker` are those of the connector of a method,
/// and `steps` are the steps in an IF or a LOOP.
record OldStep(Kind kind, Map<?, ?> fields, @Nullable Object connectorId, @Nullable Object invoker,
		List<OldStep> steps) {

	enum Kind {

		OPERATION, REQUEST, WEBHOOK, UNKNOWN_METHOD, IF, LOOP, UNKNOWN_OPERATOR

	}

	OldStep {
		steps = List.copyOf(steps);
	}

	OldStep holding(List<OldStep> inner) {
		return new OldStep(kind, fields, connectorId, invoker, inner);
	}

	/// Without a value of the file: a log line can show the text of a record.
	@Override
	public String toString() {
		return "OldStep[kind=" + kind + "]";
	}

}
