package io.opencelium.core.workflow.legacy;

import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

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

	private static final String ITEM = ".item";

	private static final String NAME_OF_THE_FIELD = ".$.key";

	private static final String VALUE_OF_THE_FIELD = ".$.value";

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

	/// The value of a text of a request or of the input of a script: the expression of a webhook value, or the text
	/// with its new references. Null when a reference has no rule.
	@Nullable Object valueOf(String text) {
		// An expression is always the full value. So only a text that is 1 webhook value has one.
		String expression = expressionOfAWebhookValue(text, false);
		return expression != null ? Map.of(WorkflowRules.EXPRESSION_KEY, expression) : textOf(text, false);
	}

	/// The list of a `for` LOOP or the object of a `forin` LOOP: 1 reference, or the expression of a webhook value.
	/// Null for each other text.
	@Nullable String listOrObjectOf(String text) {
		String expression = expressionOfAWebhookValue(text, true);
		if (expression != null) {
			return expression;
		}
		String reference = textOf(text, false);
		return reference != null && isOneReference(reference) ? reference : null;
	}

	/// The reference to what a LOOP reads, as a reference to its element compares it: without a `?` and without the
	/// function of a type.
	@Nullable String comparedOf(OldReference reference) {
		return switch (reference.form()) {
			case COLOR, WRAPPED_COLOR -> byColor(reference, true);
			case VARIABLE -> ofAGlobalVariable(reference.inner());
			case WEBHOOK -> webhookValueOf(reference, false);
		};
	}

	/// Null when the text is not 1 webhook value. With `asACollection`, also for a type with a function: it is no list
	/// and no object.
	private @Nullable String expressionOfAWebhookValue(String text, boolean asACollection) {
		Iterator<OldReference> references = OldReference.readText(text).iterator();
		if (!references.hasNext()) {
			return null;
		}
		OldReference first = references.next();
		if (first.form() != OldReference.Form.WEBHOOK || first.start() != 0 || first.end() != text.length()
				|| asACollection && typeFunctionOf(first) != null) {
			return null;
		}
		return webhookValueOf(first, true);
	}

	/// Null when the name has no path.
	private @Nullable String webhookValueOf(OldReference reference, boolean typed) {
		String name = reference.name();
		String value = name.startsWith("[") ? null : withElements("." + name, true, this::referenceToAWebhookPath);
		if (value == null) {
			return null;
		}
		String function = typed ? typeFunctionOf(reference) : null;
		return function == null ? value : function + "(" + value + ")";
	}

	private @Nullable String referenceToAWebhookPath(String oldPath) {
		String path = OldPath.converted(oldPath, this::indexOfTheLetter);
		if (path == null) {
			return null;
		}
		String value = "{#webhook.body.$" + path + "}";
		// A call sends a single name in its body or in its query.
		if (oldPath.indexOf('.', 1) < 0 && oldPath.indexOf('[') < 0) {
			value = value + " orElse {#webhook.query.$" + path + "}";
		}
		return value;
	}

	private static @Nullable String typeFunctionOf(OldReference reference) {
		return switch (reference.type()) {
			case "string" -> "text";
			case "number", "integer" -> "number";
			case "boolean" -> "boolean";
			default -> null;
		};
	}

	private static boolean isOneReference(String text) {
		Iterator<WorkflowReference.Part> parts = WorkflowReference.readText(text).iterator();
		return parts.hasNext() && parts.next() instanceof WorkflowReference.Found && !parts.hasNext();
	}

	private @Nullable String byColor(OldReference reference, boolean mustExist) {
		OldReference.Color color = reference.byColor();
		StepScopes.Source source = color == null ? null : scopes.sourceOf(color.color());
		if (source == null) {
			return null;
		}
		PartAndPath data = dataOf(source, color);
		String rounds = roundsOf(source);
		if (data == null || rounds == null) {
			return null;
		}
		// The old engine gives an empty value for a method that did not execute. In the path of a URL, an empty value
		// would name another object, so a run must stop there.
		boolean always = source.around().isEmpty() || around.contains(source.around().getLast());
		// A LOOP compares what it reads without a `?`, and each of its elements exists.
		boolean element = OldPath.nextElementSelector(data.oldPath(), 0) != null;
		String end = mustExist || always || element ? "}" : "?}";
		String start = WorkflowRules.REFERENCE_START + source.alias() + rounds + "." + data.part();
		return withElements(data.oldPath(), false, oldPath -> referenceOf(start, oldPath, end));
	}

	private @Nullable PartAndPath dataOf(StepScopes.Source source, OldReference.Color color) {
		String side = color.ofResponse() ? "rs" : "rq";
		String data = color.data();
		if (color.ofResponse() && STATUS.equals(data)) {
			return new PartAndPath(side + STATUS, "");
		}
		if (data.startsWith(HEADER_START)) {
			return new PartAndPath(side + HEADER_START, data.substring(HEADER_START.length()));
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
		return color.ofResponse() && source.answersXml() ? null : new PartAndPath(side + BODY_START, data.substring(start));
	}

	/// The reference to the value of `oldPath`, in which a selector can read the element of a LOOP. `referenceTo` gives
	/// the reference to a path without such a selector: the full path, or the part before the first one.
	private @Nullable String withElements(String oldPath, boolean ofAWebhookValue,
			Function<String, @Nullable String> referenceTo) {
		OldPath.ElementSelector selector = OldPath.nextElementSelector(oldPath, 0);
		String reference = referenceTo.apply(selector == null ? oldPath : oldPath.substring(0, selector.start()));
		while (selector != null && reference != null) {
			int end = selector.end();
			String element = startOfTheElement(reference, selector, ofAWebhookValue);
			// A name of a field and a part of a text are texts, so no path can follow.
			if (element == null || selector.marked() && end < oldPath.length()) {
				return null;
			}
			selector = OldPath.nextElementSelector(oldPath, end);
			String below = oldPath.substring(end, selector == null ? oldPath.length() : selector.start());
			reference = referenceOf(element, below, "}");
		}
		return reference;
	}

	/// The reference to the element of the LOOP of the letter, without its `}`. Null when this LOOP does not read what
	/// `read` reads, or when its elements have no such selector.
	private @Nullable String startOfTheElement(String read, OldPath.ElementSelector selector,
			boolean ofAWebhookValue) {
		StepScopes.Block loop = blockOf(selector.letter());
		StepScopes.LoopSource source = loop == null ? null : loop.source();
		if (source == null || !read.equals(source.read())) {
			return null;
		}
		String item = WorkflowRules.REFERENCE_START + loop.alias() + ITEM;
		return switch (source.kind()) {
			case FOR -> null;
			case FORIN -> {
				if (selector.quoted()) {
					yield item + (selector.marked() ? NAME_OF_THE_FIELD : VALUE_OF_THE_FIELD);
				}
				// Without quotes, only a webhook value names a field in this way.
				yield ofAWebhookValue ? item + NAME_OF_THE_FIELD : null;
			}
			case SPLIT_STRING -> !selector.quoted() && selector.marked() ? item : null;
		};
	}

	private @Nullable String referenceOf(String start, String oldPath, String end) {
		String path = OldPath.converted(oldPath, this::indexOfTheLetter);
		return path == null ? null : start + path + end;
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

	private @Nullable String indexOfTheLetter(String letter) {
		StepScopes.Block block = blockOf(letter);
		StepScopes.LoopSource source = block == null ? null : block.source();
		return source != null && source.kind() == StepScopes.LoopKind.FOR ? indexOf(block) : null;
	}

	/// The old engine takes the first LOOP with the letter, from the outer LOOP to the inner one.
	private StepScopes.@Nullable Block blockOf(String letter) {
		return around.stream().filter(block -> letter.equals(block.letter())).findFirst().orElse(null);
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
		return withElements(inner.substring(end), false,
				oldPath -> oldPath.isEmpty() ? variable + "}" : referenceOf(variable + ".$", oldPath, "}"));
	}

	private static String escaped(String text) {
		return text.replace(WorkflowRules.REFERENCE_START, WorkflowRules.ESCAPED_REFERENCE_START);
	}

	/// `part` is for example `rs.body.$`, and `oldPath` is the old path below it.
	private record PartAndPath(String part, String oldPath) {

		/// Without the path, which is a text of the file.
		@Override
		public String toString() {
			return "PartAndPath[]";
		}

	}

}
