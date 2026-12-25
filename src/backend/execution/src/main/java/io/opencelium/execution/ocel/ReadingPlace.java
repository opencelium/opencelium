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
	 * The argument of a function with 1 argument.
	 *
	 * @param function the name of the function
	 * @param position the index of the first character of the name; 0 when no part of an expression reads the value
	 */
	record FunctionArgument(String function, int position) implements ReadingPlace {

		@Override
		public String subject() {
			return "The function `" + function + "`";
		}

		@Override
		public String valueName() {
			return "argument";
		}

	}

	/**
	 * An element of a list.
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
