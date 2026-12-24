package io.opencelium.execution.ocel;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Collectors;

import io.opencelium.execution.ocel.Expression.And;
import io.opencelium.execution.ocel.Expression.Empty;
import io.opencelium.execution.ocel.Expression.Exists;
import io.opencelium.execution.ocel.Expression.Or;
import io.opencelium.execution.ocel.Expression.OrElse;

/**
 * The 1 table of the operators that follow a value, each with its text, its level and its form. An operator of level 1
 * gets its values first, and an operator of level {@value #LAST_LEVEL} gets them last.
 * <p>
 * The operator {@code !} before a value follows no value, so it has only its level here. Directly before a word of the
 * same level it gives the opposite of that operator, for example {@code !in}.
 */
enum Operator {

	OR_ELSE("orElse", 1, new Form.Chain((_, values) -> new OrElse(values))),

	EQUAL("==", 2, new Form.Between(ComparisonOperator.EQUAL)),

	NOT_EQUAL("!=", 2, new Form.Between(ComparisonOperator.NOT_EQUAL)),

	LESS("<", 2, new Form.Between(ComparisonOperator.LESS)),

	LESS_OR_EQUAL("<=", 2, new Form.Between(ComparisonOperator.LESS_OR_EQUAL)),

	GREATER(">", 2, new Form.Between(ComparisonOperator.GREATER)),

	GREATER_OR_EQUAL(">=", 2, new Form.Between(ComparisonOperator.GREATER_OR_EQUAL)),

	CONTAINS("contains", 2, new Form.Between(ComparisonOperator.CONTAINS)),

	STARTS_WITH("startsWith", 2, new Form.Between(ComparisonOperator.STARTS_WITH)),

	ENDS_WITH("endsWith", 2, new Form.Between(ComparisonOperator.ENDS_WITH)),

	LIKE("like", 2, new Form.Between(ComparisonOperator.LIKE)),

	IN("in", 2, new Form.Between(ComparisonOperator.IN)),

	MATCHES("matches", 2, new Form.BeforeAPattern()),

	EXISTS("exists", 2, new Form.After(Exists::new)),

	EMPTY("empty", 2, new Form.After(Empty::new)),

	AND("&&", 3, new Form.Chain(And::new)),

	OR("||", 4, new Form.Chain(Or::new));

	/** The level of the operator {@code !} before a value. */
	static final int LEVEL_OF_NOT = 2;

	/** The level of the operator that gets its values last. */
	static final int LAST_LEVEL = 4;

	private static final Map<String, Operator> WORDS = Arrays.stream(values())
		.filter(Operator::isWord)
		.collect(Collectors.toUnmodifiableMap(operator -> operator.text, Function.identity()));

	/** The longest first: {@code <} is also the start of {@code <=}. */
	private static final List<Operator> SYMBOLS = Arrays.stream(values())
		.filter(operator -> !operator.isWord())
		.sorted(Comparator.comparingInt(Operator::length).reversed())
		.toList();

	private final String text;

	private final int level;

	private final Form form;

	Operator(String text, int level, Form form) {
		this.text = text;
		this.level = level;
		this.form = form;
	}

	/** @return the operator with the word as its text; empty for each other word */
	static Optional<Operator> ofWord(String word) {
		return Optional.ofNullable(WORDS.get(word));
	}

	/** @return the operator without letters that starts at the index of the text; empty when none starts there */
	static Optional<Operator> symbolAt(String text, int index) {
		for (Operator operator : SYMBOLS) {
			if (text.startsWith(operator.text, index)) {
				return Optional.of(operator);
			}
		}
		return Optional.empty();
	}

	/** @return the text of the operator that gives the comparison, for example {@code <=} */
	static String textOf(ComparisonOperator comparison) {
		return Arrays.stream(values())
			.filter(operator -> operator.form instanceof Form.Between(ComparisonOperator own) && own == comparison)
			.findFirst()
			.orElseThrow()
			.text;
	}

	/** @return the text of the operator in an expression, without a {@code !} for its opposite */
	String text() {
		return text;
	}

	/** @return the number of characters of the operator */
	int length() {
		return text.length();
	}

	int level() {
		return level;
	}

	Form form() {
		return form;
	}

	/** @return {@code true} when {@code !} directly before the operator gives its opposite */
	boolean hasOpposite() {
		return isWord() && level == LEVEL_OF_NOT;
	}

	private boolean isWord() {
		return Character.isLetter(text.charAt(0));
	}

	/** The places of the values of an operator, and the part of the tree that the operator gives. */
	sealed interface Form {

		/**
		 * 2 values or more, with the operator between them. 1 part holds all of them, so a long chain does not make the
		 * tree deeper.
		 *
		 * @param part gives the part of the tree from the start of each operator and from the values, both in the order of
		 *             the text
		 */
		record Chain(BiFunction<List<Integer>, List<Expression>, Expression> part) implements Form {

		}

		/** Exactly 1 value before the operator and 1 value after it. */
		record Between(ComparisonOperator comparison) implements Form {

		}

		/** Exactly 1 value before the operator and 1 pattern after it. */
		record BeforeAPattern() implements Form {

		}

		/**
		 * Only 1 value, before the operator.
		 *
		 * @param part gives the part of the tree from the start of the operator and from the value
		 */
		record After(BiFunction<Integer, Expression, Expression> part) implements Form {

		}

	}

}
