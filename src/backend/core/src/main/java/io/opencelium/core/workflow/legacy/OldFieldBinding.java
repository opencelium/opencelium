package io.opencelium.core.workflow.legacy;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.path.InvokerPath;

/// What 1 old field binding gives its targets: the old reference that it only copies, or else a stop script.
record OldFieldBinding(@Nullable String copied, Map<String, Object> stopScript) {

	private static final String CAUSE = "a field binding";

	private static final String COPY_SCRIPT = "RESULT_VAR = VAR_0;";

	private static final String VARIABLE = "VAR_";

	private static final String FIRST_VARIABLE_LINE_START = "//var " + VARIABLE + "0 = ";

	private static final String LINE_END = ";";

	/// No path of a workflow needs a longer old reference, and its conversion for each target would need much time.
	private static final int MAX_CHARACTERS_OF_A_COPIED_REFERENCE = 2 * InvokerPath.MAX_LENGTH;

	static OldFieldBinding of(Map<?, ?> binding) {
		Object enhancement = binding.get("enhancement");
		// Another form than an object can hide a script.
		if (enhancement != null && !(enhancement instanceof Map)) {
			return new OldFieldBinding(null, StopScript.field(CAUSE, null));
		}
		Map<?, ?> parts = enhancement instanceof Map<?, ?> object ? object : Map.of();
		Object script = parts.get("expertCode");
		boolean none = script == null || script instanceof String text && text.isBlank();
		if (!none && !(script instanceof String text && COPY_SCRIPT.equals(text.strip()))) {
			return new OldFieldBinding(null, StopScript.field(CAUSE, script));
		}
		Object from = binding.get("from");
		// Without a script, nothing says which of 2 references the field gets.
		boolean unclear = none && from instanceof List<?> references && references.size() > 1;
		String copied = unclear ? null : copiedBy(parts.get("expertVar"), from);
		return new OldFieldBinding(copied, StopScript.field(CAUSE, copied != null ? copied : referencesOf(from)));
	}

	/// Without the reference and the code, which repeat texts of the file.
	@Override
	public String toString() {
		return "OldFieldBinding[]";
	}

	/// Only 1 reference without a text around it: another text would go to the external system as it is.
	private static @Nullable String copiedBy(@Nullable Object variables, @Nullable Object from) {
		String value = firstVariableOf(variables, from);
		return value != null && value.length() <= MAX_CHARACTERS_OF_A_COPIED_REFERENCE
				&& OldReference.foundIn(value) == OldReference.Found.ALONE ? value : null;
	}

	/// The old engine reads the line of `VAR_0`. Only a list without a variable leaves the choice to `from`: a line in
	/// another form can name another reference.
	private static @Nullable String firstVariableOf(@Nullable Object variables, @Nullable Object from) {
		if (variables != null && !(variables instanceof String)) {
			return null;
		}
		String list = variables instanceof String text ? text : "";
		Optional<String> first = list.lines()
			.map(String::strip)
			.filter(line -> line.startsWith(FIRST_VARIABLE_LINE_START))
			.findFirst();
		if (first.isPresent()) {
			String value = first.get().substring(FIRST_VARIABLE_LINE_START.length());
			return value.endsWith(LINE_END) ? value.substring(0, value.length() - LINE_END.length()) : value;
		}
		return !list.contains(VARIABLE) && from instanceof List<?> references && !references.isEmpty()
				? referenceOf(references.getFirst()) : null;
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
