package io.opencelium.execution.path;

/** What the read of 1 page of a list gives: the values of the paths of the pagination, or why there are none. */
public sealed interface PageReading {

	/**
	 * The page has a JSON body or no body.
	 *
	 * @param count    the number of the array elements of the page. A value that is no array is 1 element. The number is 0
	 *                 for an empty body, for an empty page array, for a page array that is {@code null}, and for a page
	 *                 without a page array.
	 * @param elements the JSON texts of the array elements with a comma between them; empty for a page without an element
	 * @param around   the JSON text of the other parts of the body; {@code null} when the caller did not ask for it, and for
	 *                 a page without an element
	 * @param total    the JSON value at the path of the number of all elements; {@code null} when the path finds none
	 * @param more     the JSON value at the path that tells if a next page exists; {@code null} when the path finds none
	 * @param next     the JSON value at the path of the cursor or of the URL of the next page; {@code null} when the path
	 *                 finds none
	 */
	record Read(int count, String elements, Around around, Object total, Object more, Object next)
			implements PageReading {

		/** Only the number of the elements: the other parts are values of the page, and a log line shows a record. */
		@Override
		public String toString() {
			return "Read[count=" + count + "]";
		}

	}

	/** At least 1 error condition of the operation applies to the page. */
	record ConditionApplies(ConditionsResult.Applies conditions) implements PageReading {

	}

	/** The page or the evaluation of a path in it is above a limit of the run. */
	record AboveLimit() implements PageReading {

	}

	/** The body is a text, because it has no JSON media type or no correct JSON. */
	record NoJson() implements PageReading {

	}

	/**
	 * The compact JSON text of a body in 2 parts, without the page array between them.
	 *
	 * @param before the text before the page array; empty when the body is the page array
	 * @param after  the text after the page array; empty when the body is the page array
	 */
	record Around(String before, String after) {

		/** Only the lengths: the texts are parts of the body, which can hold a credential. */
		@Override
		public String toString() {
			return "Around[before=" + before.length() + ", after=" + after.length() + "]";
		}

	}

}
