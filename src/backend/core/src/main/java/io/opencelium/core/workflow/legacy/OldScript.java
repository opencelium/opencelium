package io.opencelium.core.workflow.legacy;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.workflow.rules.WorkflowRules;
import io.opencelium.execution.script.ScriptForm;

/// The JavaScript code of 1 old field binding as a script of a workflow. 1 object is for all targets of the binding:
/// each one converts the references, which are by the name of their input, from its own place.
record OldScript(String code, String oldCode, Map<String, String> references) {

	/// The start of the name of each variable of the old engine, and of its input.
	static final String VARIABLE = "VAR_";

	static final String VARIABLE_NAME = VARIABLE + "[0-9]+";

	/// Code that never writes the variable gives null.
	private static final String CODE_START = "var RESULT_VAR = null;\n";

	private static final String CODE_END = "\nreturn RESULT_VAR;";

	private static final String NEW_INPUT_START = "REF_";

	private static final Pattern NEW_INPUT = Pattern.compile(NEW_INPUT_START + "[0-9]+");

	/// A call of a function of the old engine. After 1 point, the name is a method of a value, but `...` is no such
	/// point.
	private static final Pattern CALL = Pattern
		.compile("(?<!\\p{javaJavaIdentifierPart})(?<!(?<!\\.)\\.)(set|ref|" + VARIABLE_NAME + ")\\s*\\(");

	private static final Pattern CALL_OF_REF = Pattern.compile("ref\\(\"([^\"\\\\\\r\\n]*)\"\\)");

	OldScript {
		references = Collections.unmodifiableMap(new LinkedHashMap<>(references));
	}

	/// Null when the code or a variable has no rule.
	static @Nullable OldScript of(String oldCode, Map<String, @Nullable String> variables) {
		// A save refuses such a code, and each target would repeat it. `length` counts some characters 2 times.
		if (oldCode.length() > 2 * WorkflowRules.CODE_MAX_CHARACTERS) {
			return null;
		}
		Map<String, String> references = new LinkedHashMap<>();
		for (Map.Entry<String, @Nullable String> variable : variables.entrySet()) {
			String reference = variable.getValue();
			if (reference == null || !OldReference.isOneShortReference(reference)) {
				return null;
			}
			references.put(variable.getKey(), reference);
		}
		String body = withNewInputs(oldCode, references);
		// Each input costs time for each target, so there are no more inputs than a save accepts.
		if (body == null || references.size() > WorkflowRules.SCRIPT_MAX_INPUTS) {
			return null;
		}
		return new OldScript(CODE_START + body + CODE_END, oldCode, references);
	}

	/// Also true for a call in a comment or in a text.
	static boolean callsSet(String code) {
		return CALL.matcher(code).results().anyMatch(call -> "set".equals(call.group(1)));
	}

	static Stream<String> textsOfRef(String code) {
		Matcher ref = CALL_OF_REF.matcher(code);
		return CALL.matcher(code).results().mapMulti((call, texts) -> {
			if (ref.region(call.start(), code.length()).lookingAt()) {
				texts.accept(ref.group(1));
			}
		});
	}

	/// The script for 1 target. A reference without a rule ends it: an input accepts no stop script.
	Map<String, Object> field(Function<String, Object> valueOf) {
		Map<String, Object> inputs = new LinkedHashMap<>();
		references.forEach((name, reference) -> inputs.put(name, valueOf.apply(reference)));
		Map<String, Object> script = new LinkedHashMap<>();
		if (!inputs.isEmpty()) {
			script.put(WorkflowRules.SCRIPT_INPUTS, inputs);
		}
		script.put(StopScript.CODE, code);
		return Map.of(ScriptForm.KEY, script);
	}

	/// Without the codes and the references, which repeat texts of the file.
	@Override
	public String toString() {
		return "OldScript[]";
	}

	/// The code with a new input in place of each `ref`, or null for a call without a rule. Adds these inputs to
	/// `references`. The search also finds a call in a comment or a text, where a stop script is safe.
	private static @Nullable String withNewInputs(String code, Map<String, String> references) {
		Set<String> taken = NEW_INPUT.matcher(code).results().map(MatchResult::group).collect(Collectors.toSet());
		Map<String, String> namesByReference = new HashMap<>();
		StringBuilder changed = new StringBuilder();
		Matcher call = CALL.matcher(code);
		Matcher ref = CALL_OF_REF.matcher(code);
		int copied = 0;
		int number = 0;
		while (call.find(copied)) {
			boolean refWithAText = ref.region(call.start(), code.length()).lookingAt();
			if (!refWithAText || !OldReference.isOneShortReference(ref.group(1))) {
				return null;
			}
			String name = namesByReference.get(ref.group(1));
			if (name == null) {
				do {
					name = NEW_INPUT_START + number++;
				}
				while (taken.contains(name));
				namesByReference.put(ref.group(1), name);
				references.put(name, ref.group(1));
			}
			changed.append(code, copied, call.start()).append(name);
			copied = ref.end();
		}
		return changed.append(code, copied, code.length()).toString();
	}

}
