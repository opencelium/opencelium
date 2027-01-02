package io.opencelium.core.workflow.legacy;

import java.util.LinkedHashMap;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.workflow.rules.OpenPlaceCause;
import io.opencelium.core.workflow.rules.WorkflowRules;
import io.opencelium.execution.script.ScriptForm;

/// Converts what 1 old LOOP goes through. `items` is null when it has no rule, and then `cause` says why. `source` is
/// null when the letter of the LOOP selects nothing.
record LoopConversion(@Nullable Object items, @Nullable OpenPlaceCause cause,
		StepScopes.@Nullable LoopSource source) {

	private static final String FOR = "for ";

	private static final String FORIN = "forin ";

	private static final String SPLIT_STRING = " SplitString '";

	private static final char QUOTE = '\'';

	private static final String TEXT_INPUT = "text";

	/// The old engine ignores the empty parts at the end.
	private static final String SPLIT_CODE = """
			const parts = (text ?? '').split('%s');
			while (parts.at(-1) === '') {
			  parts.pop();
			}
			return parts;""";

	static LoopConversion of(@Nullable String expression, ReferenceConversion references) {
		if (expression == null) {
			return new LoopConversion(null, OpenPlaceCause.LIST, null);
		}
		if (expression.startsWith(FOR)) {
			return ofFor(expression.substring(FOR.length()), references);
		}
		if (expression.startsWith(FORIN)) {
			return ofForin(expression.substring(FORIN.length()), references);
		}
		return ofSplitString(expression, references);
	}

	/// Without the items, which repeat texts of the file.
	@Override
	public String toString() {
		return "LoopConversion[source=" + source + "]";
	}

	private static LoopConversion ofFor(String list, ReferenceConversion references) {
		StepScopes.LoopSource source = new StepScopes.LoopSource(StepScopes.LoopKind.FOR, null);
		try {
			return new LoopConversion(references.listOrObjectOf(list), null, source);
		}
		catch (NoRuleException refused) {
			return withoutItems(refused.openPlaceCause(), list, source, references);
		}
	}

	private static LoopConversion ofForin(String object, ReferenceConversion references) {
		try {
			String value = references.listOrObjectOf(object);
			String read = references.comparedOf(OldReference.readText(object).iterator().next());
			return new LoopConversion("entries(" + value + ")", null,
					new StepScopes.LoopSource(StepScopes.LoopKind.FORIN, read));
		}
		catch (NoRuleException refused) {
			return withoutItems(refused.openPlaceCause(), object,
					new StepScopes.LoopSource(StepScopes.LoopKind.FORIN, null), references);
		}
	}

	/// The old engine reads only a reference in braces before `SplitString`.
	private static LoopConversion ofSplitString(String expression, ReferenceConversion references) {
		OldReference text = OldReference.inBracesAt(expression, 0);
		String rest = text == null ? "" : expression.substring(text.end());
		if (!rest.startsWith(SPLIT_STRING) || rest.indexOf(QUOTE, SPLIT_STRING.length()) != rest.length() - 1) {
			return withoutItems(OpenPlaceCause.LIST, expression, null, references);
		}
		// The old engine removes the spaces around the separator.
		String separator = rest.substring(SPLIT_STRING.length(), rest.length() - 1).strip();
		String split = expression.substring(0, text.end());
		// Also without items: a reference to a part reads the same text, whatever the separator is.
		StepScopes.LoopSource source = new StepScopes.LoopSource(StepScopes.LoopKind.SPLIT_STRING,
				references.comparedOf(text));
		try {
			Object input = references.valueOf(split);
			return isPlainSeparator(separator) ? new LoopConversion(scriptOf(input, separator), null, source)
					: withoutItems(OpenPlaceCause.LIST, split, source, references);
		}
		catch (NoRuleException refused) {
			return withoutItems(refused.openPlaceCause(), split, source, references);
		}
	}

	/// `collection` is the part of the expression with the references of what the LOOP reads.
	private static LoopConversion withoutItems(OpenPlaceCause found, String collection,
			StepScopes.@Nullable LoopSource source, ReferenceConversion references) {
		OpenPlaceCause cause = references.firstCause(OpenPlaceCause.first(OpenPlaceCause.LIST, found),
				OldReference.readText(collection));
		return new LoopConversion(null, cause, source);
	}

	/// The old engine reads a separator as a regular expression.
	private static boolean isPlainSeparator(String separator) {
		return !separator.isEmpty()
				&& separator.chars().allMatch(character -> OldText.CHARACTERS_WITH_AN_ESCAPE.indexOf(character) < 0);
	}

	private static Map<String, Object> scriptOf(Object text, String separator) {
		Map<String, Object> script = new LinkedHashMap<>();
		script.put(WorkflowRules.SCRIPT_INPUTS, Map.of(TEXT_INPUT, text));
		script.put(StopScript.CODE, SPLIT_CODE.formatted(separator));
		return Map.of(ScriptForm.KEY, script);
	}

}
