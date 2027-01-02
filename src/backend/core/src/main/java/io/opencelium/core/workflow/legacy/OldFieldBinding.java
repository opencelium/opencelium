package io.opencelium.core.workflow.legacy;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.workflow.rules.OpenPlaceCause;

/// What 1 old field binding gives its targets: the old reference that it only copies, or the script of its code, or
/// else a stop script.
record OldFieldBinding(@Nullable String copied, @Nullable OldScript script, Map<String, Object> stopScript) {

	private static final String PYTHON = "python";

	private static final String JAVASCRIPT = "js";

	private static final String COPY_SCRIPT = "RESULT_VAR = VAR_0;";

	private static final String RESULT = "RESULT_VAR";

	/// Without a `;` in the reference: the old engine reads another variable after it.
	private static final Pattern VARIABLE_LINE = Pattern
		.compile("//var (" + RESULT + "|" + OldScript.VARIABLE_NAME + ") = ([^;]*);");

	static OldFieldBinding of(Map<?, ?> binding) {
		Object enhancement = binding.get("enhancement");
		// Another form than an object can hide a script.
		if (enhancement != null && !(enhancement instanceof Map)) {
			return new OldFieldBinding(null, null, StopScript.field(OpenPlaceCause.OTHER, null));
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
		String copied = unclear ? null : copiedBy(parts.get("expertVar"), from);
		return new OldFieldBinding(copied, null,
				StopScript.field(OpenPlaceCause.OTHER, copied != null ? copied : referencesOf(from)));
	}

	/// The value for 1 target, or null when it gets the stop script. `valueOf` gives the new form of an old reference.
	@Nullable Object valueFor(Function<String, @Nullable Object> valueOf) {
		if (script != null) {
			return script.field(valueOf);
		}
		return copied == null ? null : valueOf.apply(copied);
	}

	/// Without the reference and the code, which repeat texts of the file.
	@Override
	public String toString() {
		return "OldFieldBinding[]";
	}

	private static OldFieldBinding ofCode(Map<?, ?> parts, Object code, @Nullable Object from) {
		Object language = parts.get("language");
		if (!(code instanceof String text && JAVASCRIPT.equals(language))) {
			boolean python = language instanceof String name && name.startsWith(PYTHON);
			OpenPlaceCause cause = python ? OpenPlaceCause.OTHER_LANGUAGE : OpenPlaceCause.OTHER;
			return new OldFieldBinding(null, null, StopScript.field(cause, code));
		}
		Map<String, @Nullable String> variables = variablesOf(parts.get("expertVar"), from);
		OldScript script = variables == null ? null : OldScript.of(text, variables);
		return new OldFieldBinding(null, script, StopScript.field(OpenPlaceCause.OTHER, text));
	}

	/// The old engine reads the line of `VAR_0`. Only 1 reference without a text around it: another text would go to
	/// the external system as it is.
	private static @Nullable String copiedBy(@Nullable Object list, @Nullable Object from) {
		Map<String, @Nullable String> variables = variablesOf(list, from);
		String value = variables == null ? null : variables.get(OldScript.VARIABLE + "0");
		return value != null && OldReference.isOneShortReference(value) ? value : null;
	}

	/// The reference of each variable by its name, from the lines of the list of the variables. Only a list without
	/// them leaves the choice to `from`. Null when a line or `from` has another form.
	private static @Nullable Map<String, @Nullable String> variablesOf(@Nullable Object list, @Nullable Object from) {
		if (list != null && !(list instanceof String)) {
			return null;
		}
		String lines = list instanceof String text ? text : "";
		Map<String, @Nullable String> variables = new LinkedHashMap<>();
		for (String line : lines.lines().map(String::strip).filter(text -> !text.isEmpty()).toList()) {
			Matcher variable = VARIABLE_LINE.matcher(line);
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
