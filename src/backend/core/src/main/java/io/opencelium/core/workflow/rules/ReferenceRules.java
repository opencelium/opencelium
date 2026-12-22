package io.opencelium.core.workflow.rules;

import java.util.EnumSet;
import java.util.Set;
import java.util.stream.Collectors;

import io.opencelium.execution.reference.ReaderError;
import io.opencelium.execution.reference.ReaderRule;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.reference.WorkflowReference.Found;
import io.opencelium.execution.reference.WorkflowReference.Incorrect;
import io.opencelium.execution.reference.WorkflowReference.Text;

/**
 * The rules of the references in the texts of the nodes. {@link WorkflowReference} reads the references of a text, and
 * {@link ReaderRule} says which data the node with the text can read, so a run reads a reference in the same way. These
 * rules find the texts and give each reason its code.
 * <p>
 * A text gives each code 1 time, also when many of its references break the same rule: the JSON Pointer of the error
 * names the text and not the reference, so a second error would be equal to the first.
 */
final class ReferenceRules {

	private final ReaderRule readerRule;

	private final Findings errors;

	private ReferenceRules(ReaderRule readerRule, Findings errors) {
		this.readerRule = readerRule;
		this.errors = errors;
	}

	/** @param draft the draft, a JSON object whose nodes and order can break each of their rules */
	static void examine(JsonPart draft, Findings errors) {
		JsonPart nodes = draft.at(WorkflowRules.NODES);
		if (!nodes.isObject()) {
			return;
		}
		Set<String> aliases = nodes.children().map(node -> (String) node.step()).collect(Collectors.toSet());
		ReaderRule readerRule = ReaderRule.of(aliases,
				OrderRules.correctEntries(draft.at(WorkflowRules.ORDER), nodes));
		ReferenceRules rules = new ReferenceRules(readerRule, errors);
		nodes.children()
			.forEach(node -> NodeRules.partsWithReferences(node)
				.forEach(part -> rules.texts((String) node.step(), part)));
	}

	/**
	 * Examines each text in the value, at each depth. The levels of the draft are in their limit, so the recursion has a
	 * limit too.
	 *
	 * @param reader the alias of the node with the value
	 */
	private void texts(String reader, JsonPart value) {
		if (value.value() instanceof String text) {
			codesOf(reader, text).forEach(code -> errors.add(value, code));
		}
		else {
			value.children().forEach(child -> texts(reader, child));
		}
	}

	private Set<CheckCode> codesOf(String reader, String text) {
		Set<CheckCode> codes = EnumSet.noneOf(CheckCode.class);
		for (WorkflowReference.Part part : WorkflowReference.readText(text)) {
			switch (part) {
				case Text _ -> {
				}
				case Incorrect _ -> codes.add(CheckCode.INVALID_REFERENCE);
				case Found found -> readerRule.examine(reader, found.reference())
					.forEach(error -> codes.add(codeOf(error)));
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
