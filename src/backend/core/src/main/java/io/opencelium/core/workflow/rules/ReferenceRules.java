package io.opencelium.core.workflow.rules;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import io.opencelium.common.workflow.Alias;
import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.execution.reference.NodePart;
import io.opencelium.execution.reference.ReaderError;
import io.opencelium.execution.reference.ReaderRule;
import io.opencelium.execution.reference.SourceLists;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.reference.WorkflowReference.Found;
import io.opencelium.execution.reference.WorkflowReference.GlobalParam;
import io.opencelium.execution.reference.WorkflowReference.Incorrect;
import io.opencelium.execution.reference.WorkflowReference.NodeData;
import io.opencelium.execution.reference.WorkflowReference.Text;

final class ReferenceRules {

	/**
	 * The reader needs much more time for a condition than for other text, and a workflow of a few MB has space for
	 * hundreds of thousands of them.
	 */
	static final int MAX_FILTER_CONDITIONS = 1_000;

	private static final String GLOBAL_VARIABLE_START = NodeRules.REFERENCE_START + Alias.GLOBAL + ".";

	private final ReaderRule readerRule;

	private final CorrectExpressions expressions;

	private final Findings errors;

	private int filterConditions;

	private final List<GlobalVariableText> globalVariableTexts = new ArrayList<>();

	private ReferenceRules(ReaderRule readerRule, CorrectExpressions expressions, Findings errors) {
		this.readerRule = readerRule;
		this.expressions = expressions;
		this.errors = errors;
	}

	static List<GlobalVariableText> examine(JsonPart draft, DraftScripts scripts, CorrectExpressions expressions,
			Findings errors) {
		JsonPart nodes = draft.at(WorkflowRules.NODES);
		if (!nodes.isObject()) {
			return List.of();
		}
		Set<String> aliases = nodes.children().map(node -> (String) node.step()).collect(Collectors.toSet());
		Set<String> divided = nodes.children()
			.filter(NodeRules::isDivided)
			.map(node -> (String) node.step())
			.collect(Collectors.toSet());
		List<OrderEntry> order = OrderRules.correctEntries(draft.at(WorkflowRules.ORDER), nodes);
		ReferenceRules rules = new ReferenceRules(ReaderRule.of(aliases, order, divided), expressions, errors);
		partsOf(nodes, scripts).forEach(part -> rules.texts((String) Findings.nodeOf(part).step(), part, part));
		// The source lists read the references of the descriptions again, so only within the limit of the conditions.
		if (rules.filterConditions <= MAX_FILTER_CONDITIONS && !errors.isFull()) {
			SplitRules.examineSourceLists(nodes, SourceLists.of(order), expressions, errors);
		}
		return rules.globalVariableTexts;
	}

	private static Stream<JsonPart> partsOf(JsonPart nodes, DraftScripts scripts) {
		return Stream.concat(nodes.children().flatMap(NodeRules::partsWithReferences), scripts.inputs());
	}

	static List<GlobalVariableText> globalVariableTexts(JsonPart draft, DraftScripts scripts,
			CorrectExpressions expressions) {
		List<GlobalVariableText> found = new ArrayList<>();
		partsOf(draft.at(WorkflowRules.NODES), scripts)
			.forEach(part -> addGlobalVariableTexts(part, part, expressions, found));
		return found;
	}

	private static void addGlobalVariableTexts(JsonPart nodePart, JsonPart value, CorrectExpressions expressions,
			List<GlobalVariableText> found) {
		Optional<String> text = textWithReferences(nodePart, value, expressions);
		if (text.isEmpty()) {
			ScriptRules.childrenOutsideScripts(value)
				.forEach(child -> addGlobalVariableTexts(nodePart, child, expressions, found));
		}
		else if (text.get().contains(GLOBAL_VARIABLE_START)) {
			// Only these texts, because the read of all references of a large workflow needs much time.
			List<GlobalParam> references = new ArrayList<>();
			for (WorkflowReference.Part part : WorkflowReference.readText(text.get())) {
				if (part instanceof Found(GlobalParam reference)) {
					references.add(reference);
				}
			}
			addText(new GlobalVariableText(nodePart, value, references, List.of()), found);
		}
	}

	static Optional<String> textWithReferences(JsonPart nodePart, JsonPart value,
			CorrectExpressions expressions) {
		if (NodeRules.isExpression(nodePart, value)) {
			return Optional.of(expressions.referencesOf(value));
		}
		return value.value() instanceof String text ? Optional.of(text) : Optional.empty();
	}

	private static void addText(GlobalVariableText text, List<GlobalVariableText> found) {
		if (!text.references().isEmpty() || !text.headersOf().isEmpty()) {
			found.add(text);
		}
	}

	private void texts(String reader, JsonPart nodePart, JsonPart value) {
		if (filterConditions > MAX_FILTER_CONDITIONS || errors.isFull()) {
			return;
		}
		Optional<String> text = textWithReferences(nodePart, value, expressions);
		if (text.isPresent()) {
			List<GlobalParam> globalVariables = new ArrayList<>();
			List<String> headersOf = new ArrayList<>();
			codesOf(reader, text.get(), globalVariables, headersOf).forEach(code -> errors.add(value, code));
			addText(new GlobalVariableText(nodePart, value, globalVariables, headersOf), globalVariableTexts);
		}
		else {
			ScriptRules.childrenOutsideScripts(value).forEach(child -> texts(reader, nodePart, child));
		}
	}

	private Set<CheckCode> codesOf(String reader, String text, List<GlobalParam> globalVariables,
			List<String> headersOf) {
		Set<CheckCode> codes = EnumSet.noneOf(CheckCode.class);
		for (WorkflowReference.Part part : WorkflowReference.readText(text)) {
			switch (part) {
				case Text _ -> {
				}
				case Incorrect _ -> {
					// No more references of this text, because the read of a wrong form needs much time.
					codes.add(CheckCode.INVALID_REFERENCE);
					return codes;
				}
				case Found found -> {
					filterConditions += found.reference().filterConditions();
					if (filterConditions > MAX_FILTER_CONDITIONS) {
						codes.add(CheckCode.OUTSIDE_LIMITS);
						return codes;
					}
					readerRule.examine(reader, found.reference()).forEach(error -> codes.add(codeOf(error)));
					if (found.reference() instanceof GlobalParam reference) {
						globalVariables.add(reference);
					}
					else if (found.reference() instanceof NodeData data && data.part() == NodePart.REQUEST_HEADER) {
						headersOf.add(data.alias());
					}
				}
			}
		}
		return codes;
	}

	private static CheckCode codeOf(ReaderError error) {
		return switch (error) {
			case UNKNOWN_NODE -> CheckCode.REFERENCE_UNKNOWN_NODE;
			case NO_REQUEST, NO_RESULT -> CheckCode.INVALID_REFERENCE;
			case NOT_BEFORE -> CheckCode.REFERENCE_NOT_BEFORE;
			case OUTSIDE_LOOP -> CheckCode.REFERENCE_OUTSIDE_LOOP;
			case ROUND_SELECTOR_COUNT -> CheckCode.ROUND_SELECTOR_COUNT;
		};
	}

}
