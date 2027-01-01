package io.opencelium.core.workflow.legacy;

import java.util.Iterator;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.workflow.Alias;
import io.opencelium.core.workflow.rules.WorkflowRules;
import io.opencelium.execution.reference.WorkflowReference;

/// Converts the old references that 1 step reads. Null as a result says that a reference has no rule, so the place gets
/// a stop script. 1 object is for 1 step.
final class ReferenceConversion {

	private static final String STATUS = ".status";

	private static final String HEADER_START = ".header.$";

	private static final String BODY_START = ".body.$";

	private static final String SUCCESS = ".success";

	private static final String GLOBAL_START = Alias.GLOBAL + ".";

	private final StepScopes scopes;

	private final List<StepScopes.Block> around;

	private final ResultSize size;

	ReferenceConversion(StepScopes scopes, ResultSize size) {
		this.scopes = scopes;
		this.around = scopes.around();
		this.size = size;
	}

	ResultSize size() {
		return size;
	}

	/// The text with its new references and the escape of each other start of a reference.
	@Nullable String textOf(String text, boolean inThePathOfTheUrl) {
		StringBuilder converted = new StringBuilder();
		int copied = 0;
		for (OldReference reference : OldReference.readText(text)) {
			String result = switch (reference.form()) {
				case WRAPPED_COLOR -> byColor(reference, inThePathOfTheUrl);
				// Without braces, the end of the reference is clear only when it is the full text.
				case COLOR -> reference.start() == 0 ? byColor(reference, inThePathOfTheUrl) : null;
				case VARIABLE -> ofAGlobalVariable(reference.inner());
				case WEBHOOK -> null;
			};
			if (result == null) {
				return null;
			}
			converted.append(escaped(text.substring(copied, reference.start()))).append(result);
			copied = reference.end();
			size.requireRoomFor(converted.length());
		}
		// No copy of a text without a reference: a list can have millions of them.
		return copied == 0 ? escaped(text) : converted.append(escaped(text.substring(copied))).toString();
	}

	/// The expression of 1 reference of a condition. Without `typed`, a webhook value has no function of its type.
	@Nullable String expressionOf(OldReference reference, boolean typed) {
		return switch (reference.form()) {
			case WRAPPED_COLOR -> byColor(reference, false);
			case VARIABLE -> ofAGlobalVariable(reference.inner());
			case WEBHOOK -> {
				String value = webhookValueOf(reference, typed);
				yield value == null ? null : "(" + value + ")";
			}
			case COLOR -> null;
		};
	}

	/// An expression is always the full value. So only a text that is 1 webhook value has one.
	@Nullable Map<String, Object> webhookExpressionOf(String text) {
		String expression = expressionOfAWebhookValue(text, false);
		return expression == null ? null : Map.of(WorkflowRules.EXPRESSION_KEY, expression);
	}

	/// The items of a `for` LOOP: 1 reference, or the expression of a webhook value. The rules of a save cannot put a
	/// stop script into a LOOP, so each result that they refuse gives null here.
	@Nullable String itemsOf(OldStep loop) {
		String list = loop.listOfAForLoop();
		if (list == null) {
			return null;
		}
		String expression = expressionOfAWebhookValue(list, true);
		if (expression != null) {
			return hasOnlyCorrectReferences(expression) ? expression : null;
		}
		String reference = textOf(list, false);
		return reference != null && isOneReference(reference) ? reference : null;
	}

	/// Null when the text is not 1 webhook value. With `asAList`, also for a type with a function: it is no list.
	private @Nullable String expressionOfAWebhookValue(String text, boolean asAList) {
		Iterator<OldReference> references = OldReference.readText(text).iterator();
		if (!references.hasNext()) {
			return null;
		}
		OldReference first = references.next();
		if (first.form() != OldReference.Form.WEBHOOK || first.start() != 0 || first.end() != text.length()
				|| asAList && typeFunctionOf(first) != null) {
			return null;
		}
		return webhookValueOf(first, true);
	}

	/// Null when the name has no path.
	private @Nullable String webhookValueOf(OldReference reference, boolean typed) {
		String name = reference.name();
		String path = name.startsWith("[") ? null : OldPath.converted("." + name, this::indexOfTheLetter);
		if (path == null) {
			return null;
		}
		String value = "{#webhook.body.$" + path + "}";
		// A call sends a single name in its body or in its query.
		if (name.indexOf('.') < 0 && name.indexOf('[') < 0) {
			value = value + " orElse {#webhook.query.$" + path + "}";
		}
		String function = typed ? typeFunctionOf(reference) : null;
		return function == null ? value : function + "(" + value + ")";
	}

	private static @Nullable String typeFunctionOf(OldReference reference) {
		return switch (reference.type()) {
			case "string" -> "text";
			case "number", "integer" -> "number";
			case "boolean" -> "boolean";
			default -> null;
		};
	}

	private static boolean hasOnlyCorrectReferences(String expression) {
		for (WorkflowReference.Part part : WorkflowReference.readText(expression)) {
			if (part instanceof WorkflowReference.Incorrect) {
				return false;
			}
		}
		return true;
	}

	private static boolean isOneReference(String text) {
		Iterator<WorkflowReference.Part> parts = WorkflowReference.readText(text).iterator();
		return parts.hasNext() && parts.next() instanceof WorkflowReference.Found && !parts.hasNext();
	}

	private @Nullable String byColor(OldReference reference, boolean inThePathOfTheUrl) {
		OldReference.Color color = reference.byColor();
		StepScopes.Source source = color == null ? null : scopes.sourceOf(color.color());
		if (source == null) {
			return null;
		}
		String data = dataOf(source, color);
		String rounds = roundsOf(source);
		if (data == null || rounds == null) {
			return null;
		}
		// The old engine gives an empty value for a method that did not execute. In the path of a URL, an empty value
		// would name another object, so a run must stop there.
		boolean always = source.around().isEmpty() || around.contains(source.around().getLast());
		String missing = inThePathOfTheUrl || always ? "" : "?";
		return WorkflowRules.REFERENCE_START + source.alias() + rounds + "." + data + missing + "}";
	}

	private @Nullable String dataOf(StepScopes.Source source, OldReference.Color color) {
		String side = color.ofResponse() ? "rs" : "rq";
		String data = color.data();
		if (color.ofResponse() && STATUS.equals(data)) {
			return side + STATUS;
		}
		if (data.startsWith(HEADER_START)) {
			return pathOf(side + HEADER_START, data.substring(HEADER_START.length()));
		}
		int start;
		if (data.startsWith(BODY_START)) {
			start = BODY_START.length();
		}
		else if (color.ofResponse() && data.startsWith(SUCCESS + ".")) {
			start = SUCCESS.length();
		}
		else {
			return null;
		}
		// A path reads only JSON.
		return color.ofResponse() && source.answersXml() ? null : pathOf(side + BODY_START, data.substring(start));
	}

	private @Nullable String pathOf(String part, String oldPath) {
		String path = OldPath.converted(oldPath, this::indexOfTheLetter);
		return path == null ? null : part + path;
	}

	/// A selector for each LOOP around the method that is not around the reader: the round with the same number as that
	/// of the LOOP of the reader at the same depth, as the old engine reads it. Null without such a LOOP.
	private @Nullable String roundsOf(StepScopes.Source source) {
		List<StepScopes.Block> ofTheReader = around.stream().filter(StepScopes.Block::loop).toList();
		List<StepScopes.Block> ofTheMethod = source.around().stream().filter(StepScopes.Block::loop).toList();
		StringBuilder rounds = new StringBuilder();
		for (int depth = 0; depth < ofTheMethod.size(); depth++) {
			if (around.contains(ofTheMethod.get(depth))) {
				continue;
			}
			if (depth >= ofTheReader.size()) {
				return null;
			}
			rounds.append('[').append(indexOf(ofTheReader.get(depth))).append(']');
		}
		return rounds.toString();
	}

	/// The old engine takes the first LOOP with the letter, from the outer LOOP to the inner one.
	private @Nullable String indexOfTheLetter(String letter) {
		return around.stream()
			.filter(block -> letter.equals(block.letter()))
			.findFirst()
			.filter(StepScopes.Block::forLoop)
			.map(ReferenceConversion::indexOf)
			.orElse(null);
	}

	private static String indexOf(StepScopes.Block loop) {
		return WorkflowRules.REFERENCE_START + loop.alias() + ".index}";
	}

	private @Nullable String ofAGlobalVariable(String inner) {
		if (!inner.startsWith(GLOBAL_START)) {
			return null;
		}
		int end = GLOBAL_START.length();
		while (end < inner.length() && inner.charAt(end) != '.' && inner.charAt(end) != '[') {
			end++;
		}
		String name = inner.substring(GLOBAL_START.length(), end);
		if (!Alias.hasIdForm(name)) {
			return null;
		}
		String variable = WorkflowRules.REFERENCE_START + GLOBAL_START + name;
		if (end == inner.length()) {
			return variable + "}";
		}
		String path = pathOf(".$", inner.substring(end));
		return path == null ? null : variable + path + "}";
	}

	private static String escaped(String text) {
		return text.replace(WorkflowRules.REFERENCE_START, WorkflowRules.ESCAPED_REFERENCE_START);
	}

}
