package io.opencelium.execution.ocel;

/**
 * The place that reads a value: the field of the expression, or an operator, a function or a list in the expression. An
 * error gets its position and the subject of its message from the place.
 */
sealed interface ReadingPlace {

	/** @return the position of an error of the value */
	int position();

	/** @return the place as the subject of a sentence, for example <code>The operator `!`</code> */
	String subject();

	/** @return the name of the value at the place, for example {@code left value} */
	String valueName();

	/**
	 * The field, which reads the value of the full expression.
	 *
	 * @param name the name of the field in a workflow
	 */
	record Field(String name) implements ReadingPlace {

		@Override
		public int position() {
			return 0;
		}

		@Override
		public String subject() {
			return "The field `" + name + "`";
		}

		@Override
		public String valueName() {
			return "value";
		}

	}

	/**
	 * 1 side of an operator.
	 *
	 * @param operator the text of the operator
	 * @param side     the side with the value
	 * @param position the index of the first character of the operator
	 */
	record OperatorSide(String operator, Side side, int position) implements ReadingPlace {

		@Override
		public String subject() {
			return "The operator `" + operator + "`";
		}

		@Override
		public String valueName() {
			return side.valueName;
		}

	}

	/**
	 * An argument of a function.
	 *
	 * @param function the name of the function
	 * @param number   the number of the argument, from 1; 0 for the only argument of a function, which needs no number
	 * @param position the index of the first character of the name; 0 when no part of an expression reads the value
	 */
	record FunctionArgument(String function, int number, int position) implements ReadingPlace {

		/** The only argument of a function. */
		FunctionArgument(String function, int position) {
			this(function, 0, position);
		}

		@Override
		public String subject() {
			return "The function `" + function + "`";
		}

		@Override
		public String valueName() {
			return number == 0 ? "argument" : "argument " + number;
		}

	}

	/**
	 * An element of a list that is an argument of a function.
	 *
	 * @param list the argument with the list
	 */
	record ArgumentElement(FunctionArgument list) implements ReadingPlace {

		@Override
		public int position() {
			return list.position();
		}

		@Override
		public String subject() {
			return list.subject();
		}

		@Override
		public String valueName() {
			return "element in " + (list.number() == 0 ? "the " : "") + list.valueName();
		}

	}

	/**
	 * An element of a list in the expression.
	 *
	 * @param position the index of the opening bracket of the list
	 */
	record ListElement(int position) implements ReadingPlace {

		@Override
		public String subject() {
			return "The list";
		}

		@Override
		public String valueName() {
			return "element";
		}

	}

	/** The sides of an operator. */
	enum Side {

		/** The operator has only 1 value. */
		ONLY("value"),

		LEFT("left value"),

		RIGHT("right value");

		private final String valueName;

		Side(String valueName) {
			this.valueName = valueName;
		}

	}

}
