package io.opencelium.common.workflow;

import java.util.Optional;

public enum NodeType {

	OPERATION("operation"),

	REQUEST("request"),

	SCRIPT("script"),

	IF("if"),

	LOOP("loop"),

	PARALLEL("parallel");

	/** Each stored workflow has this text, so it must not change. */
	private final String text;

	NodeType(String text) {
		this.text = text;
	}

	public String text() {
		return text;
	}

	public static Optional<NodeType> of(String text) {
		for (NodeType type : values()) {
			if (type.text.equals(text)) {
				return Optional.of(type);
			}
		}
		return Optional.empty();
	}

}
