package io.opencelium.core.workflow.legacy;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.workflow.JsonNumbers;
import io.opencelium.core.workflow.rules.OpenPlaceCause;
import io.opencelium.execution.ocel.ExpressionReader;

/// Reads an old condition with the operator levels of the old engine: the words first, then `!`, then the comparisons,
/// then `&&`, then `||`. Equal levels go from left to right. 1 object is for 1 text.
final class OldConditionReader {

	/// An old text can be longer than its expression. Above this length, its read would only use memory.
	static final int MAX_CHARACTERS = 2 * ExpressionReader.MAX_CHARACTERS;

	/// The words that are values. The old engine compares each one as its text.
	static final Set<String> CONSTANT_WORDS = Set.of("true", "false", "null");

	private static final String NOT = "!";

	private static final String GROUP_START = "(";

	private static final String GROUP_END = ")";

	private static final String QUOTES = "'\"";

	private static final String NUMBER_PUNCTUATION = ".+-";

	private final String text;

	/// For a text between 2 junctions, in which a group can start or end.
	private final boolean aPart;

	private int position;

	private int openGroups;

	private OldConditionReader(String text, boolean aPart) {
		this.text = text;
		this.aPart = aPart;
	}

	static OldCondition read(String text) {
		return read(text, false);
	}

	/// Reads 1 of the texts of `partsOf`, also when a parenthesis of it has no partner there.
	static OldCondition readPart(String text) {
		return read(text, true);
	}

	/// The texts between the junctions, also of a condition that cannot be read.
	static List<String> partsOf(String text) {
		List<String> parts = new ArrayList<>();
		int start = 0;
		int i = 0;
		while (i < text.length()) {
			if (QUOTES.indexOf(text.charAt(i)) >= 0) {
				int end = text.indexOf(text.charAt(i), i + 1);
				i = end < 0 ? text.length() : end + 1;
			}
			else {
				OldCondition.Junction junction = junctionAt(text, i);
				if (junction == null) {
					i++;
				}
				else {
					parts.add(text.substring(start, i));
					i += junction.symbol().length();
					start = i;
				}
			}
		}
		parts.add(text.substring(start));
		return parts;
	}

	private static OldCondition.@Nullable Junction junctionAt(String text, int position) {
		for (OldCondition.Junction junction : OldCondition.Junction.values()) {
			if (text.startsWith(junction.symbol(), position)) {
				return junction;
			}
		}
		return null;
	}

	private static OldCondition read(String text, boolean aPart) {
		if (text.length() > MAX_CHARACTERS) {
			throw noRule();
		}
		OldConditionReader reader = new OldConditionReader(text, aPart);
		OldCondition condition = reader.alternatives();
		while (aPart && reader.skip(GROUP_END)) {
			// The start of this group is in an earlier part.
		}
		reader.skipWhiteSpace();
		if (reader.position != text.length()) {
			throw noRule();
		}
		return condition;
	}

	private OldCondition alternatives() {
		return chainOf(OldCondition.Junction.OR, this::requirements);
	}

	private OldCondition requirements() {
		return chainOf(OldCondition.Junction.AND, this::comparison);
	}

	/// A chain is 1 part, because a tree with 1 level for each operator would be very deep.
	private OldCondition chainOf(OldCondition.Junction junction, Supplier<OldCondition> next) {
		List<OldCondition> parts = new ArrayList<>();
		do {
			parts.add(next.get());
		}
		while (skip(junction.symbol()));
		return parts.size() == 1 ? parts.getFirst() : new OldCondition.Chain(junction, parts);
	}

	private OldCondition comparison() {
		OldCondition left = opposite();
		for (OldCondition.Sign sign = sign(); sign != null; sign = sign()) {
			left = new OldCondition.Compared(sign, left, opposite());
		}
		return left;
	}

	private OldCondition.@Nullable Sign sign() {
		for (OldCondition.Sign sign : OldCondition.Sign.values()) {
			if (skip(sign.oldSymbol())) {
				return sign;
			}
		}
		return null;
	}

	/// The old engine has an error at `!!`, and so the value after `!` starts with no `!`.
	private OldCondition opposite() {
		return skip(NOT) ? new OldCondition.Opposite(operation()) : operation();
	}

	private OldCondition operation() {
		OldCondition value = value();
		for (OldOperator operator = operator(); operator != null; operator = operator()) {
			value = new OldCondition.Applied(operator, value, argumentOf(operator));
		}
		return value;
	}

	private @Nullable OldOperator operator() {
		skipWhiteSpace();
		int start = position;
		OldOperator operator = OldOperator.ofWord(word());
		if (operator == null) {
			position = start;
		}
		return operator;
	}

	private @Nullable OldCondition argumentOf(OldOperator operator) {
		if (!operator.hasAnArgument()) {
			return null;
		}
		return operator.rule() == OldOperator.Rule.TYPE ? typeName() : value();
	}

	/// The old engine also reads the name of a type without quotes.
	private OldCondition typeName() {
		skipWhiteSpace();
		return new OldCondition.Text(isAtAQuote() ? quoted() : word());
	}

	private OldCondition value() {
		if (skip(GROUP_START)) {
			return group();
		}
		if (isAtAQuote()) {
			return textOrReference(quoted());
		}
		OldReference reference = OldReference.inBracesAt(text, position);
		if (reference != null) {
			position = reference.end();
			return new OldCondition.Value(reference);
		}
		return new OldCondition.Word(constant());
	}

	/// The limit of the levels of an expression also ends the recursion of this reader.
	private OldCondition group() {
		if (openGroups == ExpressionReader.MAX_NESTED_PARTS) {
			throw noRule();
		}
		openGroups++;
		OldCondition inside = alternatives();
		if (!skip(GROUP_END) && !aPart) {
			throw noRule();
		}
		openGroups--;
		return new OldCondition.Group(inside);
	}

	private static OldCondition textOrReference(String content) {
		OldReference first = OldReference.inBracesAt(content, 0);
		return first != null && first.end() == content.length() ? new OldCondition.Value(first)
				: new OldCondition.Text(content);
	}

	private String constant() {
		int start = position;
		while (position < text.length() && isOfAConstant(text.charAt(position))) {
			position++;
		}
		String constant = text.substring(start, position);
		if (!CONSTANT_WORDS.contains(constant) && !JsonNumbers.isNumber(constant)) {
			throw noRule();
		}
		return constant;
	}

	private static boolean isOfAConstant(char character) {
		return Character.isLetterOrDigit(character) || NUMBER_PUNCTUATION.indexOf(character) >= 0;
	}

	private boolean isAtAQuote() {
		return position < text.length() && QUOTES.indexOf(text.charAt(position)) >= 0;
	}

	/// A quoted text of the old engine has no escape.
	private String quoted() {
		int end = text.indexOf(text.charAt(position), position + 1);
		if (end < 0) {
			throw noRule();
		}
		String content = text.substring(position + 1, end);
		position = end + 1;
		return content;
	}

	private String word() {
		int start = position;
		while (position < text.length() && Character.isLetter(text.charAt(position))) {
			position++;
		}
		return text.substring(start, position);
	}

	private boolean skip(String sign) {
		skipWhiteSpace();
		boolean found = text.startsWith(sign, position);
		if (found) {
			position += sign.length();
		}
		return found;
	}

	private void skipWhiteSpace() {
		while (position < text.length() && Character.isWhitespace(text.charAt(position))) {
			position++;
		}
	}

	private static NoRuleException noRule() {
		return new NoRuleException(OpenPlaceCause.CONDITION);
	}

}
