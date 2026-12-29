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

	static final int LEVEL_OF_NOT = 2;

	static final int LAST_LEVEL = 4;

	private static final Map<String, Operator> WORDS = Arrays.stream(values())
		.filter(Operator::isWord)
		.collect(Collectors.toUnmodifiableMap(operator -> operator.text, Function.identity()));

	/** The longest first, because {@code <} is also the start of {@code <=}. */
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

	static Optional<Operator> ofWord(String word) {
		return Optional.ofNullable(WORDS.get(word));
	}

	static Optional<Operator> symbolAt(String text, int index) {
		for (Operator operator : SYMBOLS) {
			if (text.startsWith(operator.text, index)) {
				return Optional.of(operator);
			}
		}
		return Optional.empty();
	}

	static String textOf(ComparisonOperator comparison) {
		return Arrays.stream(values())
			.filter(operator -> operator.form instanceof Form.Between(ComparisonOperator own) && own == comparison)
			.findFirst()
			.orElseThrow()
			.text;
	}

	String text() {
		return text;
	}

	int length() {
		return text.length();
	}

	int level() {
		return level;
	}

	Form form() {
		return form;
	}

	boolean hasOpposite() {
		return isWord() && level == LEVEL_OF_NOT;
	}

	private boolean isWord() {
		return Character.isLetter(text.charAt(0));
	}

	sealed interface Form {

		/** A full chain is 1 part, because nothing limits the depth of a tree with 1 part for each operator. */
		record Chain(BiFunction<List<Integer>, List<Expression>, Expression> part) implements Form {

		}

		record Between(ComparisonOperator comparison) implements Form {

		}

		record BeforeAPattern() implements Form {

		}

		record After(BiFunction<Integer, Expression, Expression> part) implements Form {

		}

	}

}
