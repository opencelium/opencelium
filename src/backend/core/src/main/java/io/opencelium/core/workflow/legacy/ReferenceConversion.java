package io.opencelium.core.workflow.legacy;

import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.workflow.Alias;
import io.opencelium.core.workflow.rules.OpenPlaceCause;
import io.opencelium.core.workflow.rules.WorkflowRules;
import io.opencelium.execution.reference.WorkflowReference;

/// Converts the old references that 1 step reads. A reference without a rule ends with its cause, so the place gets a
/// stop script. 1 object is for 1 step.
final class ReferenceConversion {

	private static final String STATUS = ".status";

	private static final String HEADER_START = ".header.$";

	private static final String BODY_START = ".body.$";

	private static final String SUCCESS = ".success";

	private static final String ITEM = ".item";

	private static final String NAME_OF_THE_FIELD = ".$.key";

	private static final String VALUE_OF_THE_FIELD = ".$.value";

	private static final String GLOBAL_START = Alias.GLOBAL + ".";

	private static final String FAIL_START = ".fail.";

	/// Another text in brackets is the name of a field, which has no LOOP.
	private static final Pattern LETTER_OF_A_LOOP = Pattern.compile("[A-Za-z]|'[A-Za-z]'");

	private final StepScopes scopes;

	private final List<StepScopes.Block> around;

	private final ResultSize size;

	private final NodeLines nodeLines;

	private final Map<OldFieldBinding, Map<String, Object>> stopScriptsOfBindings = new IdentityHashMap<>();

	private final Map<OldFieldBinding, OpenPlaceCause> causesOfBindings = new IdentityHashMap<>();

	ReferenceConversion(StepScopes scopes, ResultSize size, NodeLines nodeLines) {
		this.scopes = scopes;
		this.around = scopes.around();
		this.size = size;
		this.nodeLines = nodeLines;
	}

	ResultSize size() {
		return size;
	}

	NodeLines nodeLines() {
		return nodeLines;
	}

	/// The text with its new references and the escape of each other start of a reference.
	String textOf(String text, boolean inThePathOfTheUrl) {
		StringBuilder converted = new StringBuilder();
		int copied = 0;
		for (OldReference reference : OldReference.readText(text)) {
			// A webhook value is an expression, and no text can hold one.
			if (reference.form() == OldReference.Form.WEBHOOK) {
				throw new NoRuleException(OpenPlaceCause.OTHER);
			}
			String result = newFormOf(reference, inThePathOfTheUrl);
			converted.append(escaped(text.substring(copied, reference.start()))).append(result);
			copied = reference.end();
			size.requireRoomFor(converted.length());
		}
		// No copy of a text without a reference: a list can have millions of them.
		return copied == 0 ? escaped(text) : converted.append(escaped(text.substring(copied))).toString();
	}

	/// The expression of 1 reference of a condition. Without `typed`, a webhook value has no function of its type.
	String expressionOf(OldReference reference, boolean typed) {
		return switch (reference.form()) {
			case WRAPPED_COLOR -> byColor(reference, false);
			case VARIABLE -> ofAGlobalVariable(reference.inner());
			case WEBHOOK -> "(" + webhookValueOf(reference, typed) + ")";
			case COLOR -> throw new NoRuleException(OpenPlaceCause.CONDITION);
		};
	}

	/// The value of a text of a request or of the input of a script: the expression of a webhook value, or the text
	/// with its new references.
	Object valueOf(String text) {
		// An expression is always the full value. So only a text that is 1 webhook value has one.
		String expression = expressionOfAWebhookValue(text, false);
		return expression != null ? Map.of(WorkflowRules.EXPRESSION_KEY, expression) : textOf(text, false);
	}

	/// The list of a `for` LOOP or the object of a `forin` LOOP: 1 reference, or the expression of a webhook value.
	/// Each other text has no rule.
	String listOrObjectOf(String text) {
		String expression = expressionOfAWebhookValue(text, true);
		if (expression != null) {
			return expression;
		}
		String reference = textOf(text, false);
		Iterator<WorkflowReference.Part> parts = WorkflowReference.readText(reference).iterator();
		return switch (parts.hasNext() ? parts.next() : null) {
			case WorkflowReference.Found _ when !parts.hasNext() -> reference;
			// A wrong form, for example a too long path, is what a save refuses.
			case WorkflowReference.Incorrect _ when !parts.hasNext() ->
				throw new NoRuleException(OpenPlaceCause.REFUSED);
			case null, default -> throw new NoRuleException(OpenPlaceCause.LIST);
		};
	}

	/// The reference to what a LOOP reads, as a reference to its element compares it: without a `?` and without the
	/// function of a type. Null without a rule.
	@Nullable String comparedOf(OldReference reference) {
		try {
			return newFormOf(reference, true);
		}
		catch (NoRuleException _) {
			return null;
		}
	}

	OpenPlaceCause firstCause(OpenPlaceCause known, Iterable<OldReference> references) {
		OpenPlaceCause first = known;
		for (OldReference reference : references) {
			try {
				newFormOf(reference, true);
			}
			catch (NoRuleException refused) {
				first = OpenPlaceCause.first(first, withTheFormOfThePath(reference, refused.openPlaceCause()));
			}
		}
		return first;
	}

	/// The conversion stops at its first fault, so a wrong form of the path after that fault needs a look of its own.
	private static OpenPlaceCause withTheFormOfThePath(OldReference reference, OpenPlaceCause found) {
		if (found.compareTo(OpenPlaceCause.UNKNOWN_SOURCE) <= 0) {
			return found;
		}
		String path = switch (reference.form()) {
			case COLOR, WRAPPED_COLOR -> Objects.requireNonNull(reference.byColor()).data();
			case VARIABLE -> "." + reference.inner();
			case WEBHOOK -> "." + reference.name();
		};
		// Without the marks and with each letter: what a selector can read is a question of the LOOP, not of the form.
		String converted = OldPath.converted(path.replace("]" + OldPath.NAME_MARK, "]"),
				selector -> LETTER_OF_A_LOOP.matcher(selector).matches() ? "0" : null);
		return converted != null ? found : OpenPlaceCause.UNKNOWN_SOURCE;
	}

	/// The stop script of the last binding of `target`, with the nodes of its other bindings and of `replaced`.
	Map<String, Object> stopScriptOf(FieldBindings.Target target, @Nullable Object replaced) {
		List<OldFieldBinding> bindings = target.bindings();
		OldFieldBinding last = bindings.getLast();
		if (bindings.size() == 1 && replaced == null) {
			// 1 object for all targets of a field binding in this step: each one repeats its old text.
			return stopScriptsOfBindings.computeIfAbsent(last, bound -> scriptOfTheBinding(bound, bound));
		}
		return scriptOfTheBinding(last, replaced == null ? bindings : List.of(bindings, replaced));
	}

	/// The cause is found 1 time for each binding: it can have very many references, and targets in very many values.
	private Map<String, Object> scriptOfTheBinding(OldFieldBinding binding, Object oldPart) {
		OpenPlaceCause cause = causesOfBindings.computeIfAbsent(binding,
				read -> firstCause(read.cause(), read.oldReferences()));
		return binding.stopScript(cause, nodeLines, oldPart);
	}

	private String newFormOf(OldReference reference, boolean mustExist) {
		return switch (reference.form()) {
			case WRAPPED_COLOR -> byColor(reference, mustExist);
			case COLOR -> {
				// Without braces, the end of the reference is clear only when it is the full text.
				if (reference.start() != 0) {
					throw new NoRuleException(OpenPlaceCause.UNKNOWN_SOURCE);
				}
				yield byColor(reference, mustExist);
			}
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

	private String webhookValueOf(OldReference reference, boolean typed) {
		String name = reference.name();
		if (name.startsWith("[")) {
			throw new NoRuleException(OpenPlaceCause.UNKNOWN_SOURCE);
		}
		String value = withElements("." + name, true, this::referenceToAWebhookPath);
		String function = typed ? typeFunctionOf(reference) : null;
		return function == null ? value : function + "(" + value + ")";
	}

	private String referenceToAWebhookPath(String oldPath) {
		String path = pathOf(oldPath);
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

	private String byColor(OldReference reference, boolean mustExist) {
		OldReference.Color color = reference.byColor();
		StepScopes.Source source = color == null ? null : scopes.sourceOf(color.color());
		if (source == null) {
			throw new NoRuleException(OpenPlaceCause.UNKNOWN_SOURCE);
		}
		PartAndPath data = dataOf(source, color);
		String rounds = roundsOf(source);
		if (rounds == null) {
			throw new NoRuleException(OpenPlaceCause.UNKNOWN_ROUND);
		}
		// Only after the rounds, because each other cause comes before this one.
		if (data == null) {
			throw new NoRuleException(OpenPlaceCause.OTHER);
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

	/// Null for the response of an error, which has no rule.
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
		else if (data.startsWith(FAIL_START)) {
			return null;
		}
		else {
			throw new NoRuleException(OpenPlaceCause.UNKNOWN_SOURCE);
		}
		// A path reads only JSON.
		if (color.ofResponse() && source.answersXml()) {
			throw new NoRuleException(OpenPlaceCause.XML_RESPONSE);
		}
		return new PartAndPath(side + BODY_START, data.substring(start));
	}

	/// The reference to the value of `oldPath`, in which a selector can read the element of a LOOP. `referenceTo` gives
	/// the reference to a path without such a selector: the full path, or the part before the first one.
	private String withElements(String oldPath, boolean ofAWebhookValue, UnaryOperator<String> referenceTo) {
		OldPath.ElementSelector selector = OldPath.nextElementSelector(oldPath, 0);
		String reference = referenceTo.apply(selector == null ? oldPath : oldPath.substring(0, selector.start()));
		while (selector != null) {
			int end = selector.end();
			String element = startOfTheElement(reference, selector, ofAWebhookValue);
			// A name of a field and a part of a text are texts, so no path can follow.
			if (element == null || selector.marked() && end < oldPath.length()) {
				throw new NoRuleException(OpenPlaceCause.UNKNOWN_ROUND);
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

	private String referenceOf(String start, String oldPath, String end) {
		return start + pathOf(oldPath) + end;
	}

	private String pathOf(String oldPath) {
		String path = OldPath.converted(oldPath, this::indexOfTheLetter);
		if (path == null) {
			throw new NoRuleException(OpenPlaceCause.UNKNOWN_SOURCE);
		}
		return path;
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

	private String indexOfTheLetter(String letter) {
		StepScopes.Block block = blockOf(letter);
		StepScopes.LoopSource source = block == null ? null : block.source();
		if (source == null || source.kind() != StepScopes.LoopKind.FOR) {
			throw new NoRuleException(OpenPlaceCause.UNKNOWN_ROUND);
		}
		return indexOf(block);
	}

	/// The old engine takes the first LOOP with the letter, from the outer LOOP to the inner one.
	private StepScopes.@Nullable Block blockOf(String letter) {
		return around.stream().filter(block -> letter.equals(block.letter())).findFirst().orElse(null);
	}

	private static String indexOf(StepScopes.Block loop) {
		return WorkflowRules.REFERENCE_START + loop.alias() + ".index}";
	}

	private String ofAGlobalVariable(String inner) {
		if (!inner.startsWith(GLOBAL_START)) {
			throw new NoRuleException(OpenPlaceCause.UNKNOWN_SOURCE);
		}
		int end = GLOBAL_START.length();
		while (end < inner.length() && inner.charAt(end) != '.' && inner.charAt(end) != '[') {
			end++;
		}
		String name = inner.substring(GLOBAL_START.length(), end);
		if (!Alias.hasIdForm(name)) {
			throw new NoRuleException(OpenPlaceCause.UNKNOWN_SOURCE);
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
