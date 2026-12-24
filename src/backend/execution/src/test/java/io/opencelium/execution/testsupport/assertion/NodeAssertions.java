package io.opencelium.execution.testsupport.assertion;

import java.util.List;

import io.opencelium.execution.node.IncorrectNode;
import io.opencelium.execution.node.NodeError;
import io.opencelium.execution.node.NodeErrorCode;
import io.opencelium.execution.node.NodePreparationResult;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/** Compares the errors of a node with literals. */
public final class NodeAssertions {

	/** A part of the incorrect values in the tests. An error must not show it, because a value can be a credential. */
	public static final String HIDDEN = "hidden4711";

	private NodeAssertions() {
	}

	/** @return the errors of the node; the assertion fails for a node without an error */
	public static List<NodeError> errorsOf(NodePreparationResult result) {
		return assertInstanceOf(IncorrectNode.class, result).errors();
	}

	/**
	 * @return the path and the code of each error of the node, for example
	 *         {@code /draft/nodes/createTicket_1/url NO_ADDRESS}
	 */
	public static List<String> placesOf(NodePreparationResult result) {
		return errorsOf(result).stream().map(error -> error.path() + " " + error.code()).toList();
	}

	/**
	 * Asserts that the node has 1 error and no other one, and that the error has a message without a value of the node.
	 *
	 * @param path the JSON Pointer of the incorrect field in the workflow
	 */
	public static void assertOnlyError(String path, NodeErrorCode code, NodePreparationResult result) {
		assertEquals(List.of(path + " " + code), placesOf(result));
		String message = errorsOf(result).getFirst().message();
		assertAll(() -> assertFalse(message.isBlank(), "an empty message"),
				() -> assertFalse(message.contains(HIDDEN), "a value of the node in " + message),
				() -> assertFalse(result.toString().contains(HIDDEN), "a value of the node in " + result));
	}

}
