package io.opencelium.execution.node;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import io.opencelium.execution.ocel.PreparationResult.Prepared;
import io.opencelium.execution.ocel.PreparedExpression;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.reference.WorkflowReference.GlobalParam;
import io.opencelium.execution.script.ScriptForm;

final class OpenValueReader {

	static final String EXPRESSION = "$oc_expr";

	private static final String MARKER_START = "$oc_";

	static final String REFERENCE_START = "{#";

	private final Map<String, Set<String>> secretVariables;

	private final boolean headersCanHaveASecret;

	OpenValueReader(Map<String, Set<String>> secretVariables, boolean headersCanHaveASecret) {
		this.secretVariables = secretVariables;
		this.headersCanHaveASecret = headersCanHaveASecret;
	}

	static boolean hasMarker(Map<?, ?> object) {
		return object.keySet().stream().anyMatch(name -> ((String) name).startsWith(MARKER_START));
	}

	Object read(Object value, NodeField field, Supplier<IllegalArgumentException> refusal) {
		return JsonCopy.of(value, JsonPlace.ofFull(field),
				(part, place) -> part instanceof Map<?, ?> object && ScriptForm.isScript(object)
						? scriptOf(object, place, refusal) : withoutAScript(part, place, refusal));
	}

	static Map<String, Object> inputsOf(Object inputs, JsonPlace place, Map<String, Set<String>> secretVariables,
			Supplier<IllegalArgumentException> refusal) {
		if (inputs == null) {
			return Map.of();
		}
		if (!(inputs instanceof Map<?, ?> object)) {
			throw refusal.get();
		}
		// An input of a script in a header cannot have a secret either, because nobody can tell if the result of a
		// script holds it.
		OpenValueReader reader = new OpenValueReader(secretVariables, false);
		Map<String, Object> read = new LinkedHashMap<>();
		object.forEach((name, value) -> read.put((String) name, JsonCopy.of(value, place.inside((String) name),
				(part, at) -> reader.withoutAScript(part, at, refusal))));
		return read;
	}

	private OpenValue scriptOf(Map<?, ?> object, JsonPlace place, Supplier<IllegalArgumentException> refusal) {
		if (object.size() == 1 && object.get(ScriptForm.KEY) instanceof Map<?, ?> script
				&& script.get(PlacedScript.CODE) instanceof String code) {
			JsonPlace ofTheInputs = place.inside(ScriptForm.KEY).inside(PlacedScript.INPUTS);
			return new OpenValue.OfScript(code,
					inputsOf(script.get(PlacedScript.INPUTS), ofTheInputs, secretVariables, refusal), place);
		}
		throw refusal.get();
	}

	private Object withoutAScript(Object part, JsonPlace place, Supplier<IllegalArgumentException> refusal) {
		return switch (part) {
			case String text when text.contains(REFERENCE_START) -> textWith(text, place).orElseThrow(refusal);
			case Map<?, ?> object when hasMarker(object) -> expressionOf(object, place).orElseThrow(refusal);
			case null, default -> part;
		};
	}

	private Optional<Object> textWith(String text, JsonPlace place) {
		List<OpenValue.Part> parts = new ArrayList<>();
		List<WorkflowReference> references = new ArrayList<>();
		for (WorkflowReference.Part part : WorkflowReference.readText(text)) {
			switch (part) {
				case WorkflowReference.Text(String characters) -> parts.add(new OpenValue.Text(characters));
				case WorkflowReference.Found(WorkflowReference reference) -> {
					parts.add(new OpenValue.Reference(reference));
					references.add(reference);
				}
				case WorkflowReference.Incorrect _ -> {
					return Optional.empty();
				}
			}
		}
		SecretUse secretUse = secretUseOf(references, null, place);
		if (parts.size() > 1) {
			return Optional.of(new OpenValue.OfText(List.copyOf(parts), secretUse, place));
		}
		return Optional.of(switch (parts.getFirst()) {
			case OpenValue.Text(String characters) -> characters;
			case OpenValue.Reference reference -> new OpenValue.OfReference(reference, secretUse, place);
		});
	}

	private Optional<Object> expressionOf(Map<?, ?> object, JsonPlace place) {
		if (object.size() == 1 && object.get(EXPRESSION) instanceof String text
				&& PreparedExpression.prepare(text) instanceof Prepared(PreparedExpression expression)) {
			SecretUse secretUse = secretUseOf(expression.references(),
					expression.positionOf(this::isSecret).orElse(null), place);
			return Optional.of(new OpenValue.OfExpression(expression, secretUse, place));
		}
		return Optional.empty();
	}

	private SecretUse secretUseOf(List<WorkflowReference> references, Integer position, JsonPlace place) {
		Map<String, Set<String>> addresses = new HashMap<>();
		for (WorkflowReference reference : references) {
			if (reference instanceof GlobalParam param && isSecret(param)) {
				addresses.computeIfAbsent(param.name(), name -> Set.copyOf(secretVariables.get(name)));
			}
		}
		if (addresses.isEmpty()) {
			return new SecretUse.None();
		}
		return headersCanHaveASecret && place.field().isHeader() ? new SecretUse.InAHeader(addresses)
				: new SecretUse.AtAnotherPlace(position);
	}

	private boolean isSecret(WorkflowReference reference) {
		return reference instanceof GlobalParam param && secretVariables.containsKey(param.name());
	}

}
