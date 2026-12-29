package io.opencelium.execution.paging;

import java.net.URI;

import io.opencelium.execution.path.ConditionsResult;
import io.opencelium.execution.path.ReceivedResponse;

/** What the response of 1 page of a list gives. */
public sealed interface PageResult {

	/** The page is not the last one, and the paging kind counts the pages or their elements. */
	record Next(long number) implements PageResult {

	}

	/** The page is not the last one, and it gives the cursor of the next page. */
	record NextCursor(Object value) implements PageResult {

		/** No value: a cursor can hold data of the external system, and a log line shows a record. */
		@Override
		public String toString() {
			return "NextCursor[]";
		}

	}

	/** The page is not the last one, and it gives the URL of the next page. */
	record NextUrl(URI url) implements PageResult {

		/** No URL: it can hold a credential, and a log line shows a record. */
		@Override
		public String toString() {
			return "NextUrl[]";
		}

	}

	/** The page gives a cursor or a URL that a request of the list already used, so the list would repeat its pages. */
	record RepeatedPage() implements PageResult {

	}

	/**
	 * The page gives a URL that has another scheme, host or port than the first request, no address, or a username or a
	 * password, or it gives a next value that is no text.
	 */
	record AnotherAddress() implements PageResult {

	}

	/**
	 * The page gives a cursor whose JSON text has more than {@value PageSequence#MAX_CHARACTERS} characters, or a URL with
	 * the address of the first request whose encoded path and query have more.
	 */
	record TooLongValue() implements PageResult {

	}

	/** The page is the last one. */
	record Last(ReceivedResponse response) implements PageResult {

	}

	/** At least 1 error condition of the operation applies to the page. */
	record ConditionApplies(ConditionsResult.Applies conditions) implements PageResult {

	}

	/** The page or the evaluation of a path in it is above a limit of the run. */
	record AboveLimit() implements PageResult {

	}

	/** The page has a body that is a text, because it has no JSON media type or no correct JSON. */
	record UnknownFormat() implements PageResult {

	}

}
