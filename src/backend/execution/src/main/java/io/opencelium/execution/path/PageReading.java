package io.opencelium.execution.path;

public sealed interface PageReading {

	/** {@code around} is {@code null} for a page without an element, also when the caller asked for it. */
	record Read(int count, String elements, Around around, Object total, Object more, Object next)
			implements PageReading {

		/** Only the number of the elements: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "Read[count=" + count + "]";
		}

	}

	record ConditionApplies(ConditionsResult.Applies conditions) implements PageReading {

	}

	record AboveLimit() implements PageReading {

	}

	record NoJson() implements PageReading {

	}

	record Around(String before, String after) {

		/** Only the lengths: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "Around[before=" + before.length() + ", after=" + after.length() + "]";
		}

	}

}
