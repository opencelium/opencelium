package io.opencelium.core.workflow.legacy;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.workflow.JsonNumbers;
import io.opencelium.core.workflow.rules.OpenPlaceCause;
import io.opencelium.execution.ocel.ExpressionReader;

/// Writes the expression of an old condition, with the parentheses of the old text and those that an expression needs.
/// 1 object is for 1 condition.
final class ConditionWriter {

	private static final Map<String, String> TYPES = Map.of("NUM", "number", "STR", "text", "BOOL", "boolean", "ARR",
			"list");

	/// A chain of comparisons gives 1 level of the tree for each one. An expression that a save accepts has 4 levels of
	/// the tree or less for each level of its parentheses.
	private static final int MAX_DEPTH = 4 * (ExpressionReader.MAX_NESTED_PARTS + 1);

	/// The levels of an expression: only a value can be a side of an operator without parentheses.
	private static final int VALUE = 0;

	private static final int OPERATION = 1;

	private static final int AND = 2;

	private static final int OR = 3;

	/// A date, also with a time, as a typed text of an old condition can have it.
	private static final Pattern DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}(?:[T ].*)?");

	/// A quoted text is a match of its own, so that nothing in it counts. `current_date` also starts
	/// `current_date_time`.
	private static final Pattern DATE_TOKEN = Pattern
		.compile("'[^']*'|\"[^\"]*\"|[<>]|current_date|current_time_mills|date_parse");

	private final ReferenceConversion references;

	private int depth;

	private ConditionWriter(ReferenceConversion references) {
		this.references = references;
	}

	static String expressionOf(String condition, ReferenceConversion references) {
		return new ConditionWriter(references).write(OldConditionReader.read(condition), true).text();
	}

	/// The first cause of a condition that has no rule, from each of its references and comparisons alone.
	static OpenPlaceCause causeOf(String condition, ReferenceConversion references) {
		OpenPlaceCause first = OpenPlaceCause.CONDITION;
		// A comparison can copy a long expression many times, and a longer condition has very many comparisons.
		List<String> comparisons = condition.length() > OldConditionReader.MAX_CHARACTERS ? List.of()
				: OldConditionReader.partsOf(condition);
		for (String comparison : comparisons) {
			try {
				new ConditionWriter(references).write(OldConditionReader.readPart(comparison), true);
			}
			catch (NoRuleException refused) {
				first = OpenPlaceCause.first(first, refused.openPlaceCause());
				if (comparesDates(comparison)) {
					first = OpenPlaceCause.first(first, OpenPlaceCause.DATES);
				}
			}
		}
		return references.firstCause(first, OldReference.readBraced(condition));
	}

	/// The sides of a comparison without a rule are not always clear, so the look is at its text.
	private static boolean comparesDates(String comparison) {
		StringBuilder outsideReferences = new StringBuilder();
		int copied = 0;
		for (OldReference reference : OldReference.readBraced(comparison)) {
			outsideReferences.append(comparison, copied, reference.start()).append(' ');
			copied = reference.end();
		}
		Matcher token = DATE_TOKEN.matcher(outsideReferences.append(comparison.substring(copied)));
		boolean ordered = false;
		boolean quotedDate = false;
		while (token.find()) {
			String found = token.group();
			switch (found.charAt(0)) {
				case '<', '>' -> ordered = true;
				case '\'', '"' -> quotedDate |= DATE.matcher(found.substring(1, found.length() - 1)).matches();
				default -> {
					return true;
				}
			}
		}
		return ordered && quotedDate;
	}

	/// Without `typed`, a webhook value has no function of its type.
	private Written write(OldCondition part, boolean typed) {
		if (depth == MAX_DEPTH) {
			throw noRule();
		}
		depth++;
		Written written = switch (part) {
			case OldCondition.Group(OldCondition inside) -> value(joined("(", write(inside, typed).text(), ")"));
			case OldCondition.Text(String content) -> value(textOf(content, typed).expression());
			case OldCondition.Word(String word) -> value(word);
			case OldCondition.Value(OldReference reference) -> value(references.expressionOf(reference, typed));
			case OldCondition.Opposite(OldCondition inside) -> new Written(joined("!", operand(inside)), OPERATION);
			case OldCondition.Chain chain -> chainOf(chain);
			case OldCondition.Compared compared -> comparisonOf(compared);
			case OldCondition.Applied applied -> operationOf(applied);
		};
		depth--;
		return written;
	}

	private String operand(OldCondition part) {
		return operand(part, true);
	}

	private String operand(OldCondition part, boolean typed) {
		Written written = write(part, typed);
		return written.level() == VALUE ? written.text() : joined("(", written.text(), ")");
	}

	private Written chainOf(OldCondition.Chain chain) {
		int level = chain.junction() == OldCondition.Junction.OR ? OR : AND;
		StringBuilder text = new StringBuilder();
		for (OldCondition part : chain.parts()) {
			Written next = write(part, true);
			if (!text.isEmpty()) {
				append(text, " " + chain.junction().symbol() + " ");
			}
			append(text, next.level() > level ? joined("(", next.text(), ")") : next.text());
		}
		return new Written(text.toString(), level);
	}

	private Written comparisonOf(OldCondition.Compared compared) {
		OldCondition.Sign sign = compared.sign();
		if (sign.isEquality()) {
			String word = constantWordOf(compared.right());
			if (word != null) {
				return comparisonWithAWord(compared.left(), sign, word);
			}
			word = constantWordOf(compared.left());
			if (word != null) {
				return comparisonWithAWord(compared.right(), sign, word);
			}
		}
		return new Written(
				joined(sideOf(compared.left(), sign), " ", sign.symbol(), " ", sideOf(compared.right(), sign)),
				OPERATION);
	}

	private Written comparisonWithAWord(OldCondition other, OldCondition.Sign sign, String word) {
		String operator = sign == OldCondition.Sign.EQUAL ? " in [" : " !in [";
		return new Written(joined(operand(other), operator, word, ", '", word, "']"), OPERATION);
	}

	private static @Nullable String constantWordOf(OldCondition part) {
		String constant = constantOf(part);
		return constant != null && OldConditionReader.CONSTANT_WORDS.contains(constant) ? constant : null;
	}

	/// An expression has no dates, and it orders only numbers.
	private String sideOf(OldCondition part, OldCondition.Sign sign) {
		String constant = constantOf(part);
		if (constant != null) {
			if (JsonNumbers.isNumber(constant)) {
				return constant;
			}
			if (!sign.isEquality()) {
				throw noRule();
			}
		}
		return operand(part);
	}

	/// The typed value of a part: a word, or a quoted text without a reference.
	private static @Nullable String constantOf(OldCondition part) {
		return switch (unwrapped(part)) {
			case OldCondition.Word(String word) -> word;
			case OldCondition.Text(String content) ->
				OldReference.readBraced(content).iterator().hasNext() ? null : content;
			default -> null;
		};
	}

	private Written operationOf(OldCondition.Applied applied) {
		OldOperator operator = applied.operator();
		OldCondition value = applied.value();
		boolean opposite = operator.isOpposite();
		return switch (operator.rule()) {
			case EXISTS -> test(operand(value, false), opposite, "exists");
			case EMPTY -> test(operand(value, false), opposite, "empty");
			case CONTAINS -> contains(value, argumentOf(applied), opposite);
			case CONTAINS_TEXT -> containsText(value, argumentOf(applied), opposite);
			case PROPERTY -> test(operand(value), opposite,
					"contains " + operandWithoutAList(argumentOf(applied), OpenPlaceCause.CONDITION));
			case PATTERN -> like(operand(value), opposite, patternOf(argumentOf(applied)));
			case LIST_OF_PATTERNS -> listOfPatterns(value, patternOf(argumentOf(applied)), opposite);
			case REGULAR_EXPRESSION -> matches(value, argumentOf(applied));
			case TYPE -> type(value, argumentOf(applied));
		};
	}

	private static OldCondition argumentOf(OldCondition.Applied applied) {
		return Objects.requireNonNull(applied.argument());
	}

	private static Written test(String value, boolean opposite, String test) {
		return new Written(joined(value, opposite ? " !" : " ", test), OPERATION);
	}

	private Written contains(OldCondition value, OldCondition argument, boolean opposite) {
		if (!isList(argument)) {
			return test(operand(value), opposite, "contains " + operand(argument));
		}
		// The old engine stops the run at 2 lists.
		if (isList(value)) {
			throw new NoRuleException(OpenPlaceCause.TWO_LISTS);
		}
		return test(operand(value), opposite, "in " + operand(argument));
	}

	private Written containsText(OldCondition value, OldCondition argument, boolean opposite) {
		String part = operandWithoutAList(argument, OpenPlaceCause.TWO_LISTS);
		String text = isList(value) ? joined("join(compact(", operand(value), "), ' | ')") : operand(value);
		return test(text, opposite, "contains " + part);
	}

	private String operandWithoutAList(OldCondition part, OpenPlaceCause causeOfAList) {
		if (isList(part)) {
			throw new NoRuleException(causeOfAList);
		}
		return operand(part);
	}

	private OldText patternOf(OldCondition part) {
		return switch (unwrapped(part)) {
			case OldCondition.Text(String content) -> textOf(content, true);
			case OldCondition.Value(OldReference reference) ->
				OldText.ofAReference(references.expressionOf(reference, true));
			default -> throw noRule();
		};
	}

	/// `like` knows only `*`, so `_` and a `*` of the old text need a regular expression.
	private static Written like(String value, boolean opposite, OldText pattern) {
		return pattern.hasInALiteral('_') || pattern.hasInALiteral('*')
				? test(value, opposite, "matches " + pattern.quotedRegularExpression())
				: test(value, opposite, "like " + pattern.likeExpression());
	}

	private Written listOfPatterns(OldCondition value, OldText patterns, boolean opposite) {
		// The converter cannot divide a value of a run into patterns.
		if (patterns.isOneReference()) {
			throw noRule();
		}
		List<OldText> parts = patterns.partsOfAList();
		if (parts.isEmpty()) {
			throw noRule();
		}
		String left = operand(value);
		if (parts.size() == 1) {
			return like(left, opposite, parts.getFirst());
		}
		StringBuilder any = new StringBuilder();
		for (OldText part : parts) {
			if (!any.isEmpty()) {
				append(any, " || ");
			}
			append(any, joined("(", like(left, false, part).text(), ")"));
		}
		return opposite ? new Written(joined("!(", any.toString(), ")"), OPERATION)
				: new Written(any.toString(), OR);
	}

	private Written matches(OldCondition value, OldCondition argument) {
		if (!(unwrapped(argument) instanceof OldCondition.Text(String content))) {
			throw noRule();
		}
		return test(operand(value), false, "matches " + textOf(content, true).quotedLiteral());
	}

	private Written type(OldCondition value, OldCondition argument) {
		String type = argument instanceof OldCondition.Text(String name) ? TYPES.get(name) : null;
		if (type == null) {
			throw noRule();
		}
		return new Written(joined("type(", operand(value), ") in ['", type, "', 'null']"), OPERATION);
	}

	private static boolean isList(OldCondition part) {
		return unwrapped(part) instanceof OldCondition.Value(OldReference reference)
				&& (reference.inner().contains("[*]") || reference.inner().contains("[]")
						|| reference.form() == OldReference.Form.WEBHOOK && "array".equals(reference.type()));
	}

	private static OldCondition unwrapped(OldCondition part) {
		OldCondition inside = part;
		while (inside instanceof OldCondition.Group(OldCondition next)) {
			inside = next;
		}
		return inside;
	}

	private OldText textOf(String content, boolean typed) {
		return OldText.of(content, reference -> references.expressionOf(reference, typed));
	}

	private static Written value(String text) {
		return new Written(text, VALUE);
	}

	private static String joined(String... texts) {
		StringBuilder joined = new StringBuilder();
		for (String text : texts) {
			append(joined, text);
		}
		return joined.toString();
	}

	/// An `AllowList` repeats its left value for each pattern, so the text has no limit without this one.
	private static void append(StringBuilder expression, String text) {
		if (expression.length() + text.length() > ExpressionReader.MAX_CHARACTERS) {
			throw noRule();
		}
		expression.append(text);
	}

	private static NoRuleException noRule() {
		return new NoRuleException(OpenPlaceCause.CONDITION);
	}

	private record Written(String text, int level) {

		/// Without the text, which repeats texts of the file.
		@Override
		public String toString() {
			return "Written[level=" + level + "]";
		}

	}

}
