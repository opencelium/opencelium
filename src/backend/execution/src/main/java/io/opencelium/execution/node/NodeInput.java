package io.opencelium.execution.node;

import java.util.Map;

import io.opencelium.execution.path.PathLimits;

/**
 * The data of 1 node that are the same for each execution of the node in a run. The preparation reads them 1 time. The
 * record holds the JSON of the caller and no copy, so the caller changes it only after the preparation has ended.
 *
 * @param alias     the alias of the node
 * @param path      the JSON Pointer of the node in the workflow, for example {@code /draft/nodes/createCI_1}
 * @param node      the JSON object of the node as the workflow holds it, with its {@code type}. A value in it is a
 *                  {@link Map}, a {@link java.util.List}, a {@link String}, a {@link Number}, a {@link Boolean} or
 *                  {@code null}
 * @param limits    the limits of the run; the size of a response body is one of them
 * @param maxPages  the limit of the run for the pages of 1 list
 * @param connector the connector of an {@code operation} node; {@code null} for a {@code request} node
 */
public record NodeInput(String alias, String path, Map<String, ?> node, PathLimits limits, int maxPages,
		NodeConnector connector) {

	/**
	 * The data of a {@code request} node, which has no connector. It has no paging, so it has 1 page. The parameters are
	 * the ones of the record.
	 */
	public NodeInput(String alias, String path, Map<String, ?> node, PathLimits limits) {
		this(alias, path, node, limits, 1, null);
	}

	/**
	 * Without the node and its connector: the URL, a header, the body and the value of an item can hold a credential, and
	 * a log line shows a record.
	 */
	@Override
	public String toString() {
		return "NodeInput[alias=" + alias + ", path=" + path + ", limits=" + limits + ", maxPages=" + maxPages + "]";
	}

}
