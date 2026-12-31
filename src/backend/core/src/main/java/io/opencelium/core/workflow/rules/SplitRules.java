package io.opencelium.core.workflow.rules;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import io.opencelium.common.workflow.NodeType;
import io.opencelium.common.workflow.OnError;
import io.opencelium.common.workflow.WhenEmpty;
import io.opencelium.execution.path.BodyPlace;
import io.opencelium.execution.script.ScriptForm;

import static io.opencelium.core.workflow.rules.FieldTable.Field.necessary;
import static io.opencelium.core.workflow.rules.FieldTable.Field.optional;

final class SplitRules {

	private static final String LIST = "list";

	private static final int MIN_ITEMS = 1;

	private static final int MAX_ITEMS = 100_000;

	private static final int MIN_BYTES = 1000;

	private static final int MAX_BYTES = 100_000_000;

	private static final FieldTable FIELDS = FieldTable.of(
			necessary(LIST, ValueRules.textWith(list -> BodyPlace.of(list).isPresent())),
			optional("maxItems", ValueRules.wholeNumber(MIN_ITEMS, MAX_ITEMS)),
			optional("maxBytes", ValueRules.wholeNumber(MIN_BYTES, MAX_BYTES)),
			optional("onError", ValueRules.textWith(text -> OnError.of(text).isPresent())),
			optional("whenEmpty", ValueRules.textWith(text -> WhenEmpty.of(text).isPresent())));

	private SplitRules() {
	}

	static void examine(JsonPart split, Findings errors) {
		ValueRules.object(FIELDS::examine).accept(split, errors);
	}

	static void examineLists(JsonPart draft, Findings errors) {
		JsonPart nodes = draft.at(WorkflowRules.NODES);
		if (!nodes.isObject()) {
			return;
		}
		nodes.children().forEach(node -> NodeRules.typeOf(node).ifPresent(type -> {
			switch (type) {
				case OPERATION, REQUEST -> list(node, type == NodeType.OPERATION, errors);
				case SCRIPT, IF, LOOP, PARALLEL -> {
				}
			}
		}));
	}

	private static void list(JsonPart node, boolean placeholders, Findings errors) {
		JsonPart list = node.at(NodeRules.SPLIT).at(LIST);
		// Another value has an error of the field already.
		Optional<BodyPlace> path = list.value() instanceof String text ? BodyPlace.of(text) : Optional.empty();
		if (path.isEmpty()) {
			return;
		}
		JsonPart request = node.at(NodeRules.REQUEST_VALUES);
		Optional<BodyPlace.Found> found = request.has(NodeRules.BODY)
				? path.get().in(request.at(NodeRules.BODY).value(), SplitRules::isAValueOfTheRun) : Optional.empty();
		if (found.isEmpty()) {
			errors.add(list, CheckCode.SPLIT_LIST_PLACE);
		}
		else if (ContentTypeRules.givesAnotherFormatThanJson(node, placeholders)) {
			errors.add(list, CheckCode.SPLIT_BODY_FORMAT);
		}
		else if (found.get().value() instanceof List<?>) {
			errors.add(list, CheckCode.SPLIT_ELEMENT_FORM);
		}
	}

	private static boolean isAValueOfTheRun(Map<?, ?> object) {
		return object.containsKey(ExpressionRules.EXPRESSION) || ScriptForm.isScript(object);
	}

}
