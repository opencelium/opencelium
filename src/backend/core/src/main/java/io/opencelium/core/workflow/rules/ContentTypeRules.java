package io.opencelium.core.workflow.rules;

import java.util.List;
import java.util.Optional;

import io.opencelium.common.invoker.BodyKind;
import io.opencelium.common.workflow.NodeType;

final class ContentTypeRules {

	private static final String HEADER_NAME = "content-type";

	private ContentTypeRules() {
	}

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
	 * Spaces around a name permit many headers with this name, and the field can have megabytes. So the field is read 1
	 * time for all of them, and only for a node with such a header.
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
