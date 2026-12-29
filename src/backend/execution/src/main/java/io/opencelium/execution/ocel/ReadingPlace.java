package io.opencelium.execution.ocel;

sealed interface ReadingPlace {

	int position();

	String subject();

	String valueName();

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

	record FunctionArgument(String function, int number, int position) implements ReadingPlace {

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

	enum Side {

		ONLY("value"),

		LEFT("left value"),

		RIGHT("right value");

		private final String valueName;

		Side(String valueName) {
			this.valueName = valueName;
		}

	}

}
