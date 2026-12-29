package io.opencelium.core.workflow;

import java.util.Map;
import java.util.Set;

public sealed interface WorkflowsByKey {

	/// Each key has the needed access level. Only for a level above `VIEW`, the sender is confirmed too.
	record Permitted(Map<String, WorkflowForTrigger> workflows) implements WorkflowsByKey {

		public Permitted {
			workflows = Map.copyOf(workflows);
		}

	}

	/// Workflow keys. An unknown key and a key without access are both in `notFound`.
	record Refused(Set<String> notFound, Set<String> tooLow) implements WorkflowsByKey {

		public Refused {
			notFound = Set.copyOf(notFound);
			tooLow = Set.copyOf(tooLow);
		}

	}

}
