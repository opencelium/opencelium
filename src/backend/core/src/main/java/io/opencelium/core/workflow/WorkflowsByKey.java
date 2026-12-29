package io.opencelium.core.workflow;

import java.util.Map;
import java.util.Set;

public sealed interface WorkflowsByKey {

	/// Each key has the needed access level, and the sender is confirmed.
	record Permitted(Map<String, WorkflowForTrigger> workflows) implements WorkflowsByKey {

	}

	/// Workflow keys. An unknown key and a key without access are both in `notFound`.
	record Refused(Set<String> notFound, Set<String> tooLow) implements WorkflowsByKey {

	}

}
