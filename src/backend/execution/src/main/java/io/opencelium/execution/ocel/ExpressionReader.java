package io.opencelium.execution.ocel;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import io.opencelium.common.invoker.PlaceholderText;
import io.opencelium.execution.ocel.Expression.Comparison;
import io.opencelium.execution.ocel.Expression.FixedWord;
import io.opencelium.execution.ocel.Expression.Not;
import io.opencelium.execution.ocel.Expression.NumberValue;
import io.opencelium.execution.ocel.Expression.Placeholder;
import io.opencelium.execution.ocel.Expression.Reference;
import io.opencelium.execution.ocel.Expression.TextValue;
import io.opencelium.execution.reference.WorkflowReference;

/**
 * Reads an expression of a workflow, for example <code>{#loop_1.item.$.state} == 'open'</code>. The check of a workflow
 * and a run read each expression here, so the 2 always agree about the meaning of an expression.
 * <p>
 * An expression comes from the request of an HTTP client. The reader examines each reference only for its end, because
 * the reader of a reference examines the form.
 * <p>
 * The reader is a Pratt parser: it goes through the text 1 time, from left to right, and {@link Operator} gives the level
 * of each operator. After each value it reads the next operator, and the level of that operator says which part of the
 * tree gets the value. Only a parenthesis makes the recursion deeper, and the parentheses in each other have a limit, so
 * no expression fills the stack of the thread.
 * <p>
 * The digits of a number have a limit too. The time for the read of a number grows with the square of its digits, and a
 * calculation with a number such as {@code 1e500000000} can fill the memory.
 */
public final class ExpressionReader {

	/** The largest number of characters of an expression. A character is 1 UTF-16 unit, as in a JavaScript text. */
	public static final int MAX_CHARACTERS = 10_000;

	/** The largest number of parentheses in each other. */
	public static final int MAX_NESTED_PARENTHESES = 50;

	/** The largest number of digits before and after the point of a number together. A zero at the start counts too. */
	public static final int MAX_DIGITS = 34;

	/** The largest number of digits in the exponent of a number. A zero at the start counts too. */
	public static final int MAX_EXPONENT_DIGITS = 4;

	private static final char NOT = '!';

	private static final char OPEN_PARENTHESIS = '(';

	private static final char CLOSE_PARENTHESIS = ')';

	private static final char QUOTE = '\'';

	private static final char ESCAPE = '\\';

	private static final char OPEN_BRACE = '{';

	private static final char CLOSE_BRACE = '}';

	private static final String REFERENCE_START = "{#";

	/** The start of a reference with 1 more character. In other texts it gives the text of the start. */
	private static final String ESCAPED_REFERENCE_START = "{##";

	private static final char MINUS = '-';

	private static final char POINT = '.';

	private final String text;

	/** The index of the first character that the reader has not read. */
	private int position;

	private int openParentheses;

	/**
	 * The operator after the last value, which no part of the tree has yet. {@code null} when a closing parenthesis or the
	 * end of the text is after that value.
	 */
	private NextOperator next;

	private ExpressionReader(String text) {
		this.text = text;
	}

	/**
	 * @param text the full text of 1 expression, also a text that is not correct
	 * @return the tree of the expression, or its first error
	 */
	public static ExpressionResult read(String text) {
		if (text.length() > MAX_CHARACTERS) {
			return new ExpressionResult.Incorrect(ExpressionError.OUTSIDE_LIMITS, 0);
		}
		try {
			return new ExpressionResult.Correct(new ExpressionReader(text).fullText());
		}
		catch (IncorrectExpressionException incorrect) {
			return incorrect.result();
		}
	}

	/**
	 * Reads 1 of several expressions whose patterns have their limits together.
	 *
	 * @param text   the full text of 1 expression, also a text that is not correct
	 * @param budget the counter of the patterns, which gets each pattern of the expression
	 * @return the tree of the expression, or its first error
	 */
	public static ExpressionResult read(String text, PatternBudget budget) {
		throw new UnsupportedOperationException();
	}

	private Expression fullText() {
		Expression tree = part(Operator.LAST_LEVEL);
		if (!isAtTheEnd()) {
			// Only a closing parenthesis without an opening one ends a part before the end of the text.
			throw syntaxError(position);
		}
		return tree;
	}

	/**
	 * Reads values and operators up to an operator of a later level, a closing parenthesis or the end of the text. The
	 * operators of 1 part have a level that increases from left to right, because each value after an operator takes the
	 * operators of the earlier levels. So an operator with the level of the operator before it, or with an earlier level,
	 * cannot follow it without parentheses.
	 *
	 * @param lastLevel the last level of an operator of the part; 0 for 1 value without an operator
	 */
	private Expression part(int lastLevel) {
		skipWhiteSpace();
		int level = 0;
		Expression left;
		if (lastLevel >= Operator.LEVEL_OF_NOT && isAt(NOT)) {
			position++;
			level = Operator.LEVEL_OF_NOT;
			left = new Not(part(level - 1));
		}
		else {
			left = value();
			readOperator();
		}
		while (next != null && next.operator().level() <= lastLevel) {
			if (next.operator().level() <= level) {
				throw syntaxError(next.start());
			}
			level = next.operator().level();
			left = partOf(next, left);
		}
		return left;
	}

	/**
	 * @param current the operator after the value, which is also {@link #next}
	 * @param left    the value before the operator
	 */
	private Expression partOf(NextOperator current, Expression left) {
		Operator operator = current.operator();
		Expression part = switch (operator.form()) {
			case Operator.Form.Chain chain -> {
				List<Expression> values = new ArrayList<>();
				values.add(left);
				while (next != null && next.operator() == operator) {
					values.add(part(operator.level() - 1));
				}
				yield chain.part().apply(values);
			}
			case Operator.Form.Between between ->
				new Comparison(between.comparison(), left, part(operator.level() - 1));
			case Operator.Form.After after -> {
				readOperator();
				yield after.part().apply(left);
			}
		};
		return current.opposite() ? new Not(part) : part;
	}

	/** Reads the operator after a value. A text that is no operator is incorrect from its first character. */
	private void readOperator() {
		skipWhiteSpace();
		if (isAtTheEnd() || isAt(CLOSE_PARENTHESIS)) {
			next = null;
			return;
		}
		int start = position;
		Optional<Operator> symbol = Operator.symbolAt(text, start);
		boolean opposite = symbol.isEmpty() && isAt(NOT);
		int wordStart = opposite ? start + 1 : start;
		Operator operator = symbol
			.or(() -> Operator.ofWord(wordAt(wordStart)).filter(word -> !opposite || word.hasOpposite()))
			.orElseThrow(() -> syntaxError(start));
		position = wordStart + operator.length();
		next = new NextOperator(operator, opposite, start);
	}

	private Expression value() {
		if (isAtTheEnd()) {
			throw syntaxError(position);
		}
		return switch (text.charAt(position)) {
			case OPEN_PARENTHESIS -> group();
			case OPEN_BRACE -> text.startsWith(REFERENCE_START, position) ? reference() : placeholder();
			case QUOTE -> quotedText();
			case MINUS, '0', '1', '2', '3', '4', '5', '6', '7', '8', '9' -> number();
			default -> fixedWord();
		};
	}

	private Expression group() {
		if (openParentheses == MAX_NESTED_PARENTHESES) {
			throw outsideLimits(position);
		}
		openParentheses++;
		position++;
		Expression inside = part(Operator.LAST_LEVEL);
		if (isAtTheEnd()) {
			throw syntaxError(position);
		}
		// The part takes each operator, so it can only end at the closing parenthesis.
		position++;
		openParentheses--;
		return inside;
	}

	private Reference reference() {
		int start = position;
		if (text.startsWith(ESCAPED_REFERENCE_START, start)) {
			throw syntaxError(start + REFERENCE_START.length());
		}
		int end = WorkflowReference.endOf(text, start);
		if (end < 0) {
			throw syntaxError(text.length());
		}
		position = end;
		return new Reference(start, end);
	}

	private Placeholder placeholder() {
		int start = position;
		int nameStart = start + 1;
		position = PlaceholderText.endOfItemName(text, nameStart);
		if (position == nameStart || !isAt(CLOSE_BRACE)) {
			throw syntaxError(position);
		}
		position++;
		return new Placeholder(start, position);
	}

	private TextValue quotedText() {
		StringBuilder characters = new StringBuilder();
		position++;
		while (!isAt(QUOTE)) {
			if (isAt(ESCAPE)) {
				position++;
				if (!isAt(QUOTE) && !isAt(ESCAPE)) {
					throw syntaxError(position);
				}
			}
			if (isAtTheEnd()) {
				throw syntaxError(position);
			}
			characters.append(text.charAt(position));
			position++;
		}
		position++;
		return new TextValue(characters.toString());
	}

	/**
	 * A number in the JSON form. A letter, a digit or a point directly after it is incorrect, for example in {@code 01} and
	 * in {@code 1.5.2}. The limits come after the form, and before the value: each number inside them has a value.
	 */
	private NumberValue number() {
		int start = position;
		if (isAt(MINUS)) {
			position++;
		}
		int digits;
		if (isAt('0')) {
			position++;
			digits = 1;
		}
		else {
			digits = digits();
		}
		if (isAt(POINT)) {
			position++;
			digits += digits();
		}
		int exponentDigits = 0;
		if (isAt('e') || isAt('E')) {
			position++;
			if (isAt('+') || isAt(MINUS)) {
				position++;
			}
			exponentDigits = digits();
		}
		if (isAt(POINT) || !wordAt(position).isEmpty()) {
			throw syntaxError(position);
		}
		if (digits > MAX_DIGITS || exponentDigits > MAX_EXPONENT_DIGITS) {
			throw outsideLimits(start);
		}
		return new NumberValue(new BigDecimal(text.substring(start, position)));
	}

	/**
	 * Reads 1 digit or more.
	 *
	 * @return the number of digits
	 */
	private int digits() {
		int start = position;
		while (isAtADigit()) {
			position++;
		}
		if (position == start) {
			throw syntaxError(position);
		}
		return position - start;
	}

	private FixedWord fixedWord() {
		String word = wordAt(position);
		FixedWord value = switch (word) {
			case "true" -> FixedWord.TRUE;
			case "false" -> FixedWord.FALSE;
			case "null" -> FixedWord.NULL;
			default -> throw syntaxError(position);
		};
		position += word.length();
		return value;
	}

	/** @return the letters and the digits from the index up to the first other character; empty when it has none */
	private String wordAt(int start) {
		int end = start;
		while (end < text.length() && Character.isLetterOrDigit(text.charAt(end))) {
			end++;
		}
		return text.substring(start, end);
	}

	private void skipWhiteSpace() {
		while (isAt(' ') || isAt('\t') || isAt('\n') || isAt('\r')) {
			position++;
		}
	}

	private boolean isAtADigit() {
		return !isAtTheEnd() && text.charAt(position) >= '0' && text.charAt(position) <= '9';
	}

	private boolean isAt(char character) {
		return !isAtTheEnd() && text.charAt(position) == character;
	}

	private boolean isAtTheEnd() {
		return position == text.length();
	}

	/** @param place the index of the incorrect character; the length of the text for a missing end */
	private static IncorrectExpressionException syntaxError(int place) {
		return new IncorrectExpressionException(ExpressionError.SYNTAX, place);
	}

	/** @param place the start of the part above the limit */
	private static IncorrectExpressionException outsideLimits(int place) {
		return new IncorrectExpressionException(ExpressionError.OUTSIDE_LIMITS, place);
	}

	/**
	 * An operator that the reader has read, and that no part of the tree has yet.
	 *
	 * @param opposite {@code true} when {@code !} is directly before the operator
	 * @param start    the index of the first character of the operator, with the {@code !}
	 */
	private record NextOperator(Operator operator, boolean opposite, int start) {

	}

}
