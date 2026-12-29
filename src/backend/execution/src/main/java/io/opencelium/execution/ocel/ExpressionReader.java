package io.opencelium.execution.ocel;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import io.opencelium.common.invoker.PlaceholderText;
import io.opencelium.execution.ocel.Expression.Comparison;
import io.opencelium.execution.ocel.Expression.FixedWord;
import io.opencelium.execution.ocel.Expression.FunctionCall;
import io.opencelium.execution.ocel.Expression.ListValue;
import io.opencelium.execution.ocel.Expression.Matches;
import io.opencelium.execution.ocel.Expression.Not;
import io.opencelium.execution.ocel.Expression.NumberValue;
import io.opencelium.execution.ocel.Expression.Placeholder;
import io.opencelium.execution.ocel.Expression.Reference;
import io.opencelium.execution.ocel.Expression.TextValue;
import io.opencelium.execution.reference.WorkflowReference;

public final class ExpressionReader {

	public static final int MAX_CHARACTERS = 10_000;

	/** Limits the recursions of the reader and of a calculation: only these parts make them deeper. */
	public static final int MAX_NESTED_PARTS = 50;

	/** The time for the read of a number grows with the square of its digits. */
	public static final int MAX_DIGITS = 34;

	/** A calculation with a number such as {@code 1e500000000} can fill the memory. */
	public static final int MAX_EXPONENT_DIGITS = 4;

	private static final char NOT = '!';

	private static final char OPEN_PARENTHESIS = '(';

	private static final char CLOSE_PARENTHESIS = ')';

	private static final char OPEN_BRACKET = '[';

	private static final char CLOSE_BRACKET = ']';

	private static final char COMMA = ',';

	private static final char QUOTE = '\'';

	private static final char ESCAPE = '\\';

	private static final char OPEN_BRACE = '{';

	private static final char CLOSE_BRACE = '}';

	private static final String REFERENCE_START = "{#";

	private static final String ESCAPED_REFERENCE_START = "{##";

	private static final char MINUS = '-';

	private static final char POINT = '.';

	private final String text;

	private final PatternBudget patterns;

	private int position;

	private int openParts;

	private NextOperator next;

	private ExpressionReader(String text, PatternBudget patterns) {
		this.text = text;
		this.patterns = patterns;
	}

	public static ExpressionResult read(String text) {
		return read(text, new PatternBudget());
	}

	public static ExpressionResult read(String text, PatternBudget budget) {
		if (text.length() > MAX_CHARACTERS) {
			return new ExpressionResult.Incorrect(ExpressionError.OUTSIDE_LIMITS, 0);
		}
		try {
			return new ExpressionResult.Correct(new ExpressionReader(text, budget).fullText());
		}
		catch (IncorrectExpressionException incorrect) {
			return incorrect.result();
		}
	}

	private Expression fullText() {
		Expression tree = part(Operator.LAST_LEVEL);
		if (!isAtTheEnd()) {
			throw syntaxError(position);
		}
		return tree;
	}

	private Expression part(int lastLevel) {
		skipWhiteSpace();
		int level = 0;
		Expression left;
		if (lastLevel >= Operator.LEVEL_OF_NOT && isAt(NOT)) {
			int start = position;
			position++;
			level = Operator.LEVEL_OF_NOT;
			left = new Not(start, part(level - 1));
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

	private Expression partOf(NextOperator current, Expression left) {
		Operator operator = current.operator();
		Expression part = switch (operator.form()) {
			case Operator.Form.Chain chain -> {
				List<Integer> starts = new ArrayList<>();
				List<Expression> values = new ArrayList<>();
				values.add(left);
				while (next != null && next.operator() == operator) {
					starts.add(next.start());
					values.add(part(operator.level() - 1));
				}
				yield chain.part().apply(starts, values);
			}
			case Operator.Form.Between between ->
				new Comparison(current.start(), between.comparison(), left, part(operator.level() - 1));
			case Operator.Form.BeforeAPattern _ -> new Matches(current.start(), left, pattern());
			case Operator.Form.After after -> {
				readOperator();
				yield after.part().apply(current.start(), left);
			}
		};
		return current.opposite() ? new Not(current.start(), part) : part;
	}

	private void readOperator() {
		skipWhiteSpace();
		if (isAtTheEnd() || isAt(COMMA) || isAt(CLOSE_PARENTHESIS) || isAt(CLOSE_BRACKET)) {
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

	private PreparedPattern pattern() {
		skipWhiteSpace();
		int start = position;
		if (!isAt(QUOTE)) {
			// Only for its error: a text that is no value at all is an error of the language and not of the pattern.
			value();
			throw incorrectPattern(start);
		}
		PreparedPattern pattern = PreparedPattern.of(quotedText().text(), start, patterns);
		readOperator();
		if (next != null && next.operator() == Operator.OR_ELSE) {
			throw incorrectPattern(start);
		}
		return pattern;
	}

	private Expression value() {
		if (isAtTheEnd()) {
			throw syntaxError(position);
		}
		return switch (text.charAt(position)) {
			case OPEN_PARENTHESIS -> group();
			case OPEN_BRACKET -> new ListValue(position, valuesUpTo(CLOSE_BRACKET, position));
			case OPEN_BRACE -> text.startsWith(REFERENCE_START, position) ? reference() : placeholder();
			case QUOTE -> quotedText();
			case MINUS, '0', '1', '2', '3', '4', '5', '6', '7', '8', '9' -> number();
			default -> fixedWordOrFunction();
		};
	}

	private Expression group() {
		open(position);
		Expression inside = part(Operator.LAST_LEVEL);
		close(CLOSE_PARENTHESIS);
		return inside;
	}

	private List<Expression> valuesUpTo(char end, int start) {
		open(start);
		List<Expression> values = new ArrayList<>();
		skipWhiteSpace();
		if (!isAt(end)) {
			values.add(part(Operator.LAST_LEVEL));
			while (isAt(COMMA)) {
				position++;
				values.add(part(Operator.LAST_LEVEL));
			}
		}
		close(end);
		return values;
	}

	private void open(int start) {
		if (openParts == MAX_NESTED_PARTS) {
			throw outsideLimits(start);
		}
		openParts++;
		position++;
	}

	private void close(char end) {
		if (!isAt(end)) {
			throw syntaxError(position);
		}
		position++;
		openParts--;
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

	private Expression fixedWordOrFunction() {
		int start = position;
		String word = wordAt(start);
		position += word.length();
		return switch (word) {
			case "true" -> FixedWord.TRUE;
			case "false" -> FixedWord.FALSE;
			case "null" -> FixedWord.NULL;
			default -> function(word, start);
		};
	}

	private FunctionCall function(String name, int start) {
		skipWhiteSpace();
		if (name.isEmpty() || !isAt(OPEN_PARENTHESIS)) {
			throw syntaxError(start);
		}
		ExpressionFunction function = ExpressionFunction.ofName(name).orElseThrow(() -> incorrectFunction(start));
		List<Expression> arguments = valuesUpTo(CLOSE_PARENTHESIS, start);
		if (!function.takes(arguments.size())) {
			throw incorrectFunction(start);
		}
		return new FunctionCall(start, function, arguments);
	}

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

	private static IncorrectExpressionException syntaxError(int place) {
		return new IncorrectExpressionException(ExpressionError.SYNTAX, place);
	}

	private static IncorrectExpressionException incorrectFunction(int place) {
		return new IncorrectExpressionException(ExpressionError.FUNCTION, place);
	}

	private static IncorrectExpressionException incorrectPattern(int place) {
		return new IncorrectExpressionException(ExpressionError.PATTERN, place);
	}

	private static IncorrectExpressionException outsideLimits(int place) {
		return new IncorrectExpressionException(ExpressionError.OUTSIDE_LIMITS, place);
	}

	private record NextOperator(Operator operator, boolean opposite, int start) {

	}

}
