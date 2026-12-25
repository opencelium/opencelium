package io.opencelium.common.workflow;

import java.util.Optional;

/**
 * The type of a node of a workflow. The field {@code type} of a node holds its text, and the type gives the other
 * fields of the node.
 */
public enum NodeType {

	/** 1 request with a configured connector. */
	OPERATION("operation"),

	/** 1 request without a connector: the node holds the target, the headers and the body. */
	REQUEST("request"),

	/** JavaScript code with a list of its inputs. It sends no request and gives its result to later nodes. */
	SCRIPT("script"),

	/** A decision: the data goes to 1 of 2 branches. */
	IF("if"),

	/** The same steps for each element of a list. */
	LOOP("loop"),

	/** 2 or more branches that execute at the same time. */
	PARALLEL("parallel");

	private final String text;

	NodeType(String text) {
		this.text = text;
	}

	/**
	 * @param text the text of the field {@code type} of a node, for example {@code operation}
	 * @return the type with the text; empty when no type has it
	 */
	public static Optional<NodeType> of(String text) {
		for (NodeType type : values()) {
			if (type.text.equals(text)) {
				return Optional.of(type);
			}
		}
		return Optional.empty();
	}

}
