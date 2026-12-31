package io.opencelium.execution.data;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.reference.WorkflowReference;

/**
 * The run calls an operation of {@code secretVariables} for each question, also on many threads at the same time. A
 * text of {@code publicValues} gets no secret mark, so it must be the one of a public item.
 */
public record RunStart(PathLimits limits, List<OrderEntry> order, Map<String, List<WorkflowReference>> references,
		Map<String, List<WorkflowReference>> elementReferences, Optional<WebhookRequest> webhook,
		Map<String, ?> globalVariables, Map<String, Supplier<String>> secretVariables,
		Map<String, Map<String, String>> publicValues) {

	public RunStart {
		Objects.requireNonNull(limits, "limits");
		Objects.requireNonNull(order, "order");
		Objects.requireNonNull(references, "references");
		Objects.requireNonNull(webhook, "webhook");
		Objects.requireNonNull(globalVariables, "globalVariables");
		Objects.requireNonNull(secretVariables, "secretVariables");
		Objects.requireNonNull(publicValues, "publicValues");
		if (!Collections.disjoint(globalVariables.keySet(), secretVariables.keySet())) {
			throw new IllegalArgumentException("A global variable is secret or not secret, but 1 name is in the 2 maps.");
		}
	}

	public RunStart(PathLimits limits, List<OrderEntry> order, Map<String, List<WorkflowReference>> references,
			Optional<WebhookRequest> webhook, Map<String, ?> globalVariables,
			Map<String, Supplier<String>> secretVariables, Map<String, Map<String, String>> publicValues) {
		this(limits, order, references, Map.of(), webhook, globalVariables, secretVariables, publicValues);
	}

	/** Without the values, which can be credentials: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "RunStart[limits=" + limits + ", webhook=" + webhook.isPresent() + ", globalVariables="
				+ globalVariables.size() + ", secretVariables=" + secretVariables.size() + ", nodesWithPublicValues="
				+ publicValues.size() + "]";
	}

}
