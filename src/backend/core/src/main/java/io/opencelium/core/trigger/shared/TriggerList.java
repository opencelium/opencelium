package io.opencelium.core.trigger.shared;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import io.opencelium.core.workflow.WorkflowForTrigger;

public final class TriggerList {

	private TriggerList() {
	}

	/// The database can give a workflow 2 times when its name changes during the read.
	public static Map<String, WorkflowForTrigger> byKey(List<WorkflowForTrigger> readable) {
		return readable.stream()
			.collect(Collectors.toMap(WorkflowForTrigger::key, Function.identity(), (_, later) -> later));
	}

	public static <T> Comparator<T> byNames(Function<T, WorkflowForTrigger> workflow, Function<T, String> name,
			Function<T, String> key) {
		return Comparator
			.comparing((T trigger) -> workflow.apply(trigger).name(), String.CASE_INSENSITIVE_ORDER)
			.thenComparing(name, String.CASE_INSENSITIVE_ORDER)
			.thenComparing(key);
	}

}
