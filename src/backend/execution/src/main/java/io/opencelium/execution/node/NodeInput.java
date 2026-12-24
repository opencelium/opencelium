package io.opencelium.execution.node;

import java.util.Map;

import io.opencelium.execution.path.PathLimits;

/**
 * The data of 1 node that are the same for each execution of the node in a run. The preparation reads them 1 time. The
 * record holds the JSON of the caller and no copy, so the caller changes it only after the preparation has ended.
 *
 * @param alias  the alias of the node
 * @param path   the JSON Pointer of the node in the workflow, for example {@code /draft/nodes/createCI_1}
 * @param node   the JSON object of the node as the workflow holds it, with its {@code type}. A value in it is a
 *               {@link Map}, a {@link java.util.List}, a {@link String}, a {@link Number}, a {@link Boolean} or
 *               {@code null}
 * @param limits the limits of the run; the size of a response body is one of them
 */
public record NodeInput(String alias, String path, Map<String, ?> node, PathLimits limits) {

	/** Without the node: its URL, a header and its body can hold a credential, and a log line shows a record. */
	@Override
	public String toString() {
		return "NodeInput[alias=" + alias + ", path=" + path + ", limits=" + limits + "]";
	}

}
