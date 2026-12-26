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
 * All data that the engine gives to the execution data of a run, 1 time, at the start of the run. The record holds the
 * objects of the caller and no copy, so the caller changes them only after the constructor of {@link ExecutionData} has
 * ended. A later change of a global variable or of a connector changes no answer of the run.
 *
 * @param limits          the limits of an evaluation for this run
 * @param order           the order of the workflow, which gives the LOOPs around each node
 * @param references      the references of each node, also in its expressions, by the alias of the node; a node that is
 *                        not in the map has no reference. The check of the workflow examined that each reader can read its
 *                        data.
 * @param webhook         the start data; empty for a run that no webhook started
 * @param globalVariables the JSON value of each global variable that is not secret, by its name; the names are
 *                        case-sensitive, and a value can be {@code null}
 * @param secretVariables for each secret global variable, by its name, the operation that gives its plaintext, which is a
 *                        text. The run calls the operation for each question and keeps no plaintext, so the engine
 *                        decrypts a secret only when a node reads it. No name of it is also in {@code globalVariables}.
 *                        The nodes of parallel branches and of parallel rounds can call 1 operation at the same time on
 *                        different threads. An operation that fails gives the node that asks an
 *                        {@link IllegalStateException}, which shows only the class of the failure.
 * @param publicValues    for each connector-operation node, by its alias, the text of each public item of its connector
 *                        that has a value, by item name. These are the values that also give the address of its request.
 *                        No protected or private item is in them. Each other node is not in the map, because it has no
 *                        connector. The nodes with 1 connector have the same map object, so that the run copies it only 1
 *                        time.
 */
public record RunStart(PathLimits limits, List<OrderEntry> order, Map<String, List<WorkflowReference>> references,
		Optional<WebhookRequest> webhook, Map<String, ?> globalVariables,
		Map<String, Supplier<String>> secretVariables, Map<String, Map<String, String>> publicValues) {

	/** @throws IllegalArgumentException when 1 name is in the 2 maps of the global variables */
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

	/** Only the limits and the numbers: the data of a run can hold a credential, and a log line shows a record. */
	@Override
	public String toString() {
		return "RunStart[limits=" + limits + ", webhook=" + webhook.isPresent() + ", globalVariables="
				+ globalVariables.size() + ", secretVariables=" + secretVariables.size() + ", nodesWithPublicValues="
				+ publicValues.size() + "]";
	}

}
