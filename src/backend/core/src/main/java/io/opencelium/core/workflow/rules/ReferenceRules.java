package io.opencelium.core.workflow.rules;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import io.opencelium.common.workflow.Alias;
import io.opencelium.execution.reference.ReaderError;
import io.opencelium.execution.reference.ReaderRule;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.reference.WorkflowReference.Found;
import io.opencelium.execution.reference.WorkflowReference.GlobalParam;
import io.opencelium.execution.reference.WorkflowReference.Incorrect;
import io.opencelium.execution.reference.WorkflowReference.Text;

/**
 * The rules of the references in the texts of the nodes. {@link WorkflowReference} reads the references of a text, and
 * {@link ReaderRule} says which data the node with the text can read, so a run reads a reference in the same way. These
 * rules find the texts and give each reason its code.
 * <p>
 * A text gives each code 1 time, also when many of its references break the same rule: the JSON Pointer of the error
 * names the text and not the reference, so a second error would be equal to the first.
 * <p>
 * The reader of a path needs much more time for a condition of a filter, and for a path with a wrong form, than for
 * other text. A workflow of a few MB has space for hundreds of thousands of them, so these rules stop early: in a text
 * at the first wrong form, and in the workflow when its conditions are over the limit or when no more error has space.
 * <p>
 * The examination also gives the references to global variables that it read, so that {@link GlobalVariableRules} does
 * not read each text a second time.
 */
final class ReferenceRules {

	/** The largest number of conditions in the filters of all references of a workflow together. */
	static final int MAX_FILTER_CONDITIONS = 1_000;

	/** The start of each reference to a global variable. */
	private static final String GLOBAL_VARIABLE_START = NodeRules.REFERENCE_START + Alias.GLOBAL + ".";

	private final ReaderRule readerRule;

	private final Findings errors;

	/** The conditions in the filters of the references that the rules have read. */
	private int filterConditions;

	private final List<GlobalVariableText> globalVariableTexts = new ArrayList<>();

	private ReferenceRules(ReaderRule readerRule, Findings errors) {
		this.readerRule = readerRule;
		this.errors = errors;
	}

	/**
	 * @param draft the draft, a JSON object whose nodes and order can break each of their rules
	 * @return each text with a reference to a global variable, in the order of the body. A reference that the examination
	 *         does not reach, for example after a wrong form in the same text, is not in the result.
	 */
	static List<GlobalVariableText> examine(JsonPart draft, Findings errors) {
		JsonPart nodes = draft.at(WorkflowRules.NODES);
		if (!nodes.isObject()) {
			return List.of();
		}
		Set<String> aliases = nodes.children().map(node -> (String) node.step()).collect(Collectors.toSet());
		ReaderRule readerRule = ReaderRule.of(aliases,
				OrderRules.correctEntries(draft.at(WorkflowRules.ORDER), nodes));
		ReferenceRules rules = new ReferenceRules(readerRule, errors);
		nodes.children()
			.forEach(node -> NodeRules.partsWithReferences(node)
				.forEach(part -> rules.texts((String) node.step(), part, part)));
		return rules.globalVariableTexts;
	}

	/**
	 * Finds the references to global variables in a stored workflow without an examination: the save examined its
	 * references. It reads only the texts that can have such a reference, because the read of all references of a large
	 * workflow needs much time.
	 *
	 * @param draft the draft of a stored workflow
	 * @return each text with a reference to a global variable, in the order of the body
	 */
	static List<GlobalVariableText> globalVariableTexts(JsonPart draft) {
		List<GlobalVariableText> found = new ArrayList<>();
		draft.at(WorkflowRules.NODES)
			.children()
			.forEach(node -> NodeRules.partsWithReferences(node)
				.forEach(part -> addGlobalVariableTexts(part, part, found)));
		return found;
	}

	private static void addGlobalVariableTexts(JsonPart nodePart, JsonPart value, List<GlobalVariableText> found) {
		if (!(value.value() instanceof String text)) {
			value.children().forEach(child -> addGlobalVariableTexts(nodePart, child, found));
		}
		else if (text.contains(GLOBAL_VARIABLE_START)) {
			List<GlobalParam> references = new ArrayList<>();
			for (WorkflowReference.Part part : WorkflowReference.readText(text)) {
				if (part instanceof Found(GlobalParam reference)) {
					references.add(reference);
				}
			}
			addText(nodePart, value, references, found);
		}
	}

	private static void addText(JsonPart nodePart, JsonPart text, List<GlobalParam> references,
			List<GlobalVariableText> found) {
		if (!references.isEmpty()) {
			found.add(new GlobalVariableText(nodePart, text, references));
		}
	}

	/**
	 * Examines each text in the value, at each depth. The levels of the draft are in their limit, so the recursion has a
	 * limit too.
	 *
	 * @param reader   the alias of the node with the value
	 * @param nodePart the part of the node that is or holds the value
	 */
	private void texts(String reader, JsonPart nodePart, JsonPart value) {
		if (filterConditions > MAX_FILTER_CONDITIONS || errors.isFull()) {
			return;
		}
		if (value.value() instanceof String text) {
			List<GlobalParam> globalVariables = new ArrayList<>();
			codesOf(reader, text, globalVariables).forEach(code -> errors.add(value, code));
			addText(nodePart, value, globalVariables, globalVariableTexts);
		}
		else {
			value.children().forEach(child -> texts(reader, nodePart, child));
		}
	}

	/** @param globalVariables gets each reference of the text to a global variable */
	private Set<CheckCode> codesOf(String reader, String text, List<GlobalParam> globalVariables) {
		Set<CheckCode> codes = EnumSet.noneOf(CheckCode.class);
		for (WorkflowReference.Part part : WorkflowReference.readText(text)) {
			switch (part) {
				case Text _ -> {
				}
				case Incorrect _ -> {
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
				}
			}
		}
		return codes;
	}

	private static CheckCode codeOf(ReaderError error) {
		return switch (error) {
			case UNKNOWN_NODE -> CheckCode.REFERENCE_UNKNOWN_NODE;
			case NO_REQUEST -> CheckCode.INVALID_REFERENCE;
			case NOT_BEFORE -> CheckCode.REFERENCE_NOT_BEFORE;
			case OUTSIDE_LOOP -> CheckCode.REFERENCE_OUTSIDE_LOOP;
			case ROUND_SELECTOR_COUNT -> CheckCode.ROUND_SELECTOR_COUNT;
		};
	}

}
