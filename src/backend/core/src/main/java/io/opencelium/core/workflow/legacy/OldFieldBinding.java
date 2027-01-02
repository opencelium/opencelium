package io.opencelium.core.workflow.legacy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.workflow.rules.OpenPlaceCause;
import io.opencelium.core.workflow.rules.WorkflowRules;

/// What 1 old field binding gives its targets: the old reference that it only copies, or the script of its code, or
/// else a stop script. `cause` and `oldReferences` give the cause of that stop script, and `oldText` its comment.
record OldFieldBinding(@Nullable String copied, @Nullable OldScript script, OpenPlaceCause cause,
		List<OldReference> oldReferences, @Nullable String oldText) {

	private static final String JAVASCRIPT = "js";

	private static final String COPY_SCRIPT = "RESULT_VAR = VAR_0;";

	private static final String RESULT = "RESULT_VAR";

	/// Without a `;` in the reference: the old engine reads another variable after it.
	private static final Pattern VARIABLE_LINE = Pattern
		.compile("//var (" + RESULT + "|" + OldScript.VARIABLE_NAME + ") = ([^;]*);");

	OldFieldBinding {
		oldReferences = List.copyOf(oldReferences);
	}

	static OldFieldBinding of(Map<?, ?> binding) {
		Object enhancement = binding.get("enhancement");
		// Another form than an object can hide a script.
		if (enhancement != null && !(enhancement instanceof Map)) {
			return new OldFieldBinding(null, null, OpenPlaceCause.OTHER, List.of(), null);
		}
		Map<?, ?> parts = enhancement instanceof Map<?, ?> object ? object : Map.of();
		Object code = parts.get("expertCode");
		boolean none = code == null || code instanceof String text && text.isBlank();
		Object from = binding.get("from");
		if (!none && !(code instanceof String text && COPY_SCRIPT.equals(text.strip()))) {
			return ofCode(parts, code, from);
		}
		// Without a script, nothing says which of 2 references the field gets.
		boolean unclear = none && from instanceof List<?> references && references.size() > 1;
		Object list = parts.get("expertVar");
		Map<String, @Nullable String> variables = variablesOf(list, from);
		String copied = unclear ? null : copiedBy(variables);
		if (copied != null) {
			return withReferences(copied, null, OpenPlaceCause.OTHER, Stream.of(copied), copied);
		}
		// A line in another form is a fault of the code. Without `from`, the comment has no reference to correct.
		boolean anotherLine = !unclear && variables == null && list != null && from instanceof List<?>;
		OpenPlaceCause cause = anotherLine ? OpenPlaceCause.CODE : OpenPlaceCause.UNKNOWN_SOURCE;
		return withReferences(null, null, cause, textsToExamine(variables, list, from), referencesOf(from));
	}

	/// The value for 1 target, or null when it gets the stop script. `valueOf` gives the new form of an old reference.
	@Nullable Object valueFor(Function<String, Object> valueOf) {
		if (script != null) {
			return script.field(valueOf);
		}
		return copied == null ? null : valueOf.apply(copied);
	}

	/// The stop script of a target, with the references as the step of the target reads them.
	Map<String, Object> stopScript(ReferenceConversion references) {
		return StopScript.field(references.firstCause(cause, oldReferences), oldText);
	}

	/// Without the reference and the code, which repeat texts of the file.
	@Override
	public String toString() {
		return "OldFieldBinding[]";
	}

	private static OldFieldBinding ofCode(Map<?, ?> parts, Object code, @Nullable Object from) {
		String text = code instanceof String string ? string : null;
		boolean javaScript = JAVASCRIPT.equals(parts.get("language"));
		Object list = parts.get("expertVar");
		Map<String, @Nullable String> variables = variablesOf(list, from);
		OldScript script = text != null && javaScript && variables != null ? OldScript.of(text, variables) : null;
		OpenPlaceCause cause;
		// Before the language: a change of a global variable is a cause in code of each language.
		if (text != null && OldScript.callsSet(text)) {
			cause = OpenPlaceCause.GLOBAL_VARIABLE_WRITE;
		}
		else if (!javaScript) {
			cause = OpenPlaceCause.OTHER_LANGUAGE;
		}
		else {
			cause = script == null ? OpenPlaceCause.CODE : OpenPlaceCause.OTHER;
		}
		Stream<String> references = Stream.concat(textsToExamine(variables, list, from),
				text == null ? Stream.empty() : OldScript.textsOfRef(text));
		return withReferences(null, script, cause, references, text);
	}

	/// A line in another form must not hide the references of the other lines and of `from` from the cause.
	private static Stream<@Nullable String> textsToExamine(@Nullable Map<String, @Nullable String> variables,
			@Nullable Object list, @Nullable Object from) {
		if (variables != null) {
			return variables.values().stream();
		}
		Stream<String> ofTheLines = linesOf(list).filter(line -> line.matches() && !RESULT.equals(line.group(1)))
			.map(line -> line.group(2));
		return Stream.concat(ofTheLines,
				from instanceof List<?> entries ? entries.stream().map(OldFieldBinding::referenceOf) : Stream.empty());
	}

	/// A text that is no short reference gives its cause here. Each step of a target reads the other ones again, so
	/// there are no more of them than a save accepts as inputs.
	private static OldFieldBinding withReferences(@Nullable String copied, @Nullable OldScript script,
			OpenPlaceCause cause, Stream<@Nullable String> texts, @Nullable String oldText) {
		OpenPlaceCause first = cause;
		List<OldReference> references = new ArrayList<>();
		for (String text : texts.distinct().limit(WorkflowRules.SCRIPT_MAX_INPUTS).toList()) {
			if (text != null && OldReference.isOneShortReference(text)) {
				references.add(OldReference.readText(text).iterator().next());
			}
			else {
				first = OpenPlaceCause.first(first, OpenPlaceCause.UNKNOWN_SOURCE);
			}
		}
		return new OldFieldBinding(copied, script, first, references, oldText);
	}

	/// The old engine reads the line of `VAR_0`. Only 1 reference without a text around it: another text would go to
	/// the external system as it is.
	private static @Nullable String copiedBy(@Nullable Map<String, @Nullable String> variables) {
		String value = variables == null ? null : variables.get(OldScript.VARIABLE + "0");
		return value != null && OldReference.isOneShortReference(value) ? value : null;
	}

	/// The reference of each variable by its name, from the lines of the list of the variables. Only a list without
	/// them leaves the choice to `from`. Null when a line or `from` has another form.
	private static @Nullable Map<String, @Nullable String> variablesOf(@Nullable Object list, @Nullable Object from) {
		if (list != null && !(list instanceof String)) {
			return null;
		}
		Map<String, @Nullable String> variables = new LinkedHashMap<>();
		for (Matcher variable : linesOf(list).toList()) {
			// Such a line can name another reference than `from`.
			if (!variable.matches()) {
				return null;
			}
			// The old engine also takes the last line of a variable.
			variables.put(variable.group(1), variable.group(2));
		}
		variables.remove(RESULT);
		if (variables.isEmpty()) {
			if (!(from instanceof List<?> entries)) {
				return null;
			}
			for (int i = 0; i < entries.size(); i++) {
				variables.put(OldScript.VARIABLE + i, referenceOf(entries.get(i)));
			}
		}
		return variables;
	}

	private static Stream<Matcher> linesOf(@Nullable Object list) {
		String lines = list instanceof String text ? text : "";
		return lines.lines().map(String::strip).filter(line -> !line.isEmpty()).map(VARIABLE_LINE::matcher);
	}

	/// The references of `from`, 1 on each line, or null without one.
	private static @Nullable String referencesOf(@Nullable Object from) {
		if (!(from instanceof List<?> entries)) {
			return null;
		}
		String references = entries.stream()
			.map(OldFieldBinding::referenceOf)
			.filter(Objects::nonNull)
			.collect(Collectors.joining("\n"));
		return references.isEmpty() ? null : references;
	}

	/// Null for an entry in another form: its texts can be a credential.
	private static @Nullable String referenceOf(Object entry) {
		if (!(entry instanceof Map<?, ?> from && from.get("color") instanceof String color
				&& from.get("type") instanceof String type && from.get("field") instanceof String field)) {
			return null;
		}
		String reference = color + ".(" + type + ")." + field;
		return OldReference.foundIn(reference) == OldReference.Found.ALONE ? reference : null;
	}

}
