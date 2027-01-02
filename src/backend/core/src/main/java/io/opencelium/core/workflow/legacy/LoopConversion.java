package io.opencelium.core.workflow.legacy;

import java.util.LinkedHashMap;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.workflow.rules.WorkflowRules;
import io.opencelium.execution.script.ScriptForm;

/// Converts what 1 old LOOP goes through. `items` is null when it has no rule, and `source` is null when the letter of
/// the LOOP selects nothing.
record LoopConversion(@Nullable Object items, StepScopes.@Nullable LoopSource source) {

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
			return new LoopConversion(null, null);
		}
		if (expression.startsWith(FOR)) {
			String list = references.listOrObjectOf(expression.substring(FOR.length()));
			return new LoopConversion(list, new StepScopes.LoopSource(StepScopes.LoopKind.FOR, null));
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

	private static LoopConversion ofForin(String object, ReferenceConversion references) {
		String value = references.listOrObjectOf(object);
		String read = value == null ? null : references.comparedOf(OldReference.readText(object).iterator().next());
		return new LoopConversion(value == null ? null : "entries(" + value + ")",
				new StepScopes.LoopSource(StepScopes.LoopKind.FORIN, read));
	}

	/// The old engine reads only a reference in braces before `SplitString`.
	private static LoopConversion ofSplitString(String expression, ReferenceConversion references) {
		OldReference text = OldReference.inBracesAt(expression, 0);
		String rest = text == null ? "" : expression.substring(text.end());
		if (!rest.startsWith(SPLIT_STRING) || rest.indexOf(QUOTE, SPLIT_STRING.length()) != rest.length() - 1) {
			return new LoopConversion(null, null);
		}
		// The old engine removes the spaces around the separator.
		String separator = rest.substring(SPLIT_STRING.length(), rest.length() - 1).strip();
		Object input = references.valueOf(expression.substring(0, text.end()));
		// Also without items: a reference to a part reads the same text, whatever the separator is.
		StepScopes.LoopSource source = new StepScopes.LoopSource(StepScopes.LoopKind.SPLIT_STRING,
				references.comparedOf(text));
		boolean converted = input != null && isPlainSeparator(separator);
		return new LoopConversion(converted ? scriptOf(input, separator) : null, source);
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
