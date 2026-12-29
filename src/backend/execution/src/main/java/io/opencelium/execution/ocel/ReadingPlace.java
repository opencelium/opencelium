package io.opencelium.execution.ocel;

/**
 * The place that reads a value: the field of the expression, or an operator, a function or a list in the expression. An
 * error gets its position and the subject of its message from the place.
 */
sealed interface ReadingPlace {

	int position();

	String subject();

	String valueName();

	/** The field, which reads the value of the full expression. */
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

	/** 1 side of an operator. */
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

	/** An argument of a function. */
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

	/** An element of a list that is an argument of a function. */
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

	/** An element of a list in the expression. */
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
