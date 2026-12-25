package io.opencelium.core.workflow.rules;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import io.opencelium.common.workflow.Alias;
import io.opencelium.execution.reference.NodePart;
import io.opencelium.execution.reference.ReaderError;
import io.opencelium.execution.reference.ReaderRule;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.reference.WorkflowReference.Found;
import io.opencelium.execution.reference.WorkflowReference.GlobalParam;
import io.opencelium.execution.reference.WorkflowReference.Incorrect;
import io.opencelium.execution.reference.WorkflowReference.NodeData;
import io.opencelium.execution.reference.WorkflowReference.Text;

/**
 * The rules of the references in the texts of the nodes. {@link WorkflowReference} reads the references of a text, and
 * {@link ReaderRule} says which data the node with the text can read, so a run reads a reference in the same way. These
 * rules find the texts and give each reason its code.
 * <p>
 * A text gives each code 1 time, also when many of its references break the same rule: the JSON Pointer of the error
 * names the text and not the reference, so a second error would be equal to the first.
 * <p>
 * In an expression, only a reference outside a quoted text is a reference, and {@link CorrectExpressions} knows these
 * places. In each other text, a quote has no effect. A script has references only in its inputs, and never in its code.
 * <p>
 * The reader of a path needs much more time for a condition of a filter, and for a path with a wrong form, than for
 * other text. A workflow of a few MB has space for hundreds of thousands of them, so these rules stop early: in a text
 * at the first wrong form, and in the workflow when its conditions are over the limit or when no more error has space.
 * <p>
 * The examination also gives the references to global variables and to the headers of a request that it read, so that
 * {@link GlobalVariableRules} does not read each text a second time.
 */
final class ReferenceRules {

	/** The largest number of conditions in the filters of all references of a workflow together. */
	static final int MAX_FILTER_CONDITIONS = 1_000;

	/** The start of each reference to a global variable. */
	private static final String GLOBAL_VARIABLE_START = NodeRules.REFERENCE_START + Alias.GLOBAL + ".";

	private final ReaderRule readerRule;

	private final CorrectExpressions expressions;

	private final Findings errors;

	/** The conditions in the filters of the references that the rules have read. */
	private int filterConditions;

	private final List<GlobalVariableText> globalVariableTexts = new ArrayList<>();

	private ReferenceRules(ReaderRule readerRule, CorrectExpressions expressions, Findings errors) {
		this.readerRule = readerRule;
		this.expressions = expressions;
		this.errors = errors;
	}

	/**
	 * @param draft       the draft, a JSON object whose nodes and order can break each of their rules
	 * @param scripts     the scripts of the draft
	 * @param expressions the correct expressions of the draft
	 * @return each text with a reference to a global variable or to the headers of a request, first those outside the
	 *         scripts, then those of the script nodes, and then those of the scripts in the fields. A reference that the
	 *         examination does not reach, for example after a wrong form in the same text, is not in the result.
	 */
	static List<GlobalVariableText> examine(JsonPart draft, DraftScripts scripts, CorrectExpressions expressions,
			Findings errors) {
		JsonPart nodes = draft.at(WorkflowRules.NODES);
		if (!nodes.isObject()) {
			return List.of();
		}
		Set<String> aliases = nodes.children().map(node -> (String) node.step()).collect(Collectors.toSet());
		ReaderRule readerRule = ReaderRule.of(aliases,
				OrderRules.correctEntries(draft.at(WorkflowRules.ORDER), nodes));
		ReferenceRules rules = new ReferenceRules(readerRule, expressions, errors);
		partsOf(nodes, scripts).forEach(part -> rules.texts((String) Findings.nodeOf(part).step(), part, part));
		return rules.globalVariableTexts;
	}

	/** Each part of the nodes that can hold a reference, and then the inputs of each script. */
	private static Stream<JsonPart> partsOf(JsonPart nodes, DraftScripts scripts) {
		return Stream.concat(nodes.children().flatMap(NodeRules::partsWithReferences), scripts.inputs());
	}

	/**
	 * Finds the references to global variables in a stored workflow without an examination: the save examined its
	 * references. It reads only the texts that can have such a reference, because the read of all references of a large
	 * workflow needs much time.
	 *
	 * @param draft       the draft of a stored workflow
	 * @param scripts     the scripts of the draft
	 * @param expressions the correct expressions of the draft
	 * @return each text with a reference to a global variable, in the order of {@link #examine}, without its references to
	 *         the headers of a request: they can give only an error, and a stored workflow gives only warnings
	 */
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
			List<GlobalParam> references = new ArrayList<>();
			for (WorkflowReference.Part part : WorkflowReference.readText(text.get())) {
				if (part instanceof Found(GlobalParam reference)) {
					references.add(reference);
				}
			}
			addText(new GlobalVariableText(nodePart, value, references, List.of()), found);
		}
	}

	/**
	 * Gives the text in which the rules look for references. An expression with another JSON type than a text has an error
	 * of its own, so the rules do not look into it.
	 *
	 * @return the full text; for an expression, only its references outside a quoted text; empty for a value that can hold
	 *         texts at a lower level
	 */
	private static Optional<String> textWithReferences(JsonPart nodePart, JsonPart value,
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

	/**
	 * Examines each text in the value, at each depth outside a script. The levels of the draft are in their limit, so the
	 * recursion has a limit too.
	 *
	 * @param reader   the alias of the node with the value
	 * @param nodePart the part of the node that is or holds the value
	 */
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

	/**
	 * @param globalVariables gets each reference of the text to a global variable
	 * @param headersOf       gets the alias of the node of each reference of the text to the headers of a request
	 */
	private Set<CheckCode> codesOf(String reader, String text, List<GlobalParam> globalVariables,
			List<String> headersOf) {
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
