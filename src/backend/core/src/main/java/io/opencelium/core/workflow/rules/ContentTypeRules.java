package io.opencelium.core.workflow.rules;

import java.util.List;
import java.util.Optional;

import io.opencelium.common.invoker.BodyKind;
import io.opencelium.common.workflow.NodeType;

/**
 * The rule of the 2 places of a node that can give the media type of its body: the field {@code contentType} and the
 * header {@code Content-Type}. The field decides how the engine writes the body, and the header goes out as the user
 * typed it. So a node can have both, and it gets a warning when the 2 give different kinds of a body: the receiver would
 * read the body in a format that it does not have.
 * <p>
 * Only a readable media type gives a kind. A text with a reference and a script give none, because only a run gives their
 * value, and in a connector operation the same is true for a placeholder. The rule gives no error, so the read of a stored
 * workflow can use it too.
 */
final class ContentTypeRules {

	/** The name of the header, in lower case. */
	private static final String HEADER_NAME = "content-type";

	private ContentTypeRules() {
	}

	/** @param draft the draft, a JSON object whose nodes can break each of their rules */
	static void examine(JsonPart draft, Findings findings) {
		JsonPart nodes = draft.at(WorkflowRules.NODES);
		if (!nodes.isObject()) {
			return;
		}
		nodes.children().forEach(node -> NodeRules.typeOf(node).ifPresent(type -> {
			switch (type) {
				case OPERATION, REQUEST -> node(node, type == NodeType.OPERATION, findings);
				case SCRIPT, IF, LOOP, PARALLEL -> {
				}
			}
		}));
	}

	/**
	 * Spaces around a name give many headers with this name, and the field can be a text of megabytes. So the field is
	 * read 1 time for all of them, and never for a node without the header.
	 */
	private static void node(JsonPart node, boolean placeholders, Findings findings) {
		List<JsonPart> headers = RequestRules.valuesByName(node.at(NodeRules.REQUEST_VALUES).at(NodeRules.HEADER))
			.filter(header -> RequestRules.nameOf(header).equals(HEADER_NAME))
			.toList();
		if (headers.isEmpty()) {
			return;
		}
		kindOf(node.at(NodeRules.CONTENT_TYPE), placeholders).ifPresent(ofTheField -> headers.stream()
			.filter(header -> kindOf(header, placeholders).filter(ofTheHeader -> ofTheHeader != ofTheField).isPresent())
			.forEach(header -> findings.addWarning(header, CheckCode.CONTENT_TYPE_MISMATCH)));
	}

	private static Optional<BodyKind> kindOf(JsonPart mediaType, boolean placeholders) {
		return mediaType.value() instanceof String text && RequestRules.runValuesIn(text, placeholders).isEmpty()
				? BodyKind.of(text) : Optional.empty();
	}

}
