package io.opencelium.execution.paging;

import java.net.URI;

import io.opencelium.execution.path.ConditionsResult;
import io.opencelium.execution.path.ReceivedResponse;

/** What the response of 1 page of a list gives. */
public sealed interface PageResult {

	/**
	 * The page is not the last one, and the paging kind counts the pages or their elements.
	 *
	 * @param number the value of the target in the request of the next page
	 */
	record Next(long number) implements PageResult {

	}

	/**
	 * The page is not the last one, and it gives the cursor of the next page.
	 *
	 * @param value the JSON value of the target in the request of the next page. It is a value of the external system, so
	 *              no part of it is a placeholder or a reference.
	 */
	record NextCursor(Object value) implements PageResult {

		/** No value: a cursor can hold data of the external system, and a log line shows a record. */
		@Override
		public String toString() {
			return "NextCursor[]";
		}

	}

	/**
	 * The page is not the last one, and it gives the URL of the next page.
	 *
	 * @param url the full URL of the request of the next page, with the address of the first request. It has an escape
	 *            sequence for each character that a URL does not permit, for example for a brace.
	 */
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

	/**
	 * The page is the last one.
	 *
	 * @param response the 1 response of the list: the body of the first page with the array elements of all pages, and
	 *                 the status code and the headers of the last page
	 */
	record Last(ReceivedResponse response) implements PageResult {

	}

	/**
	 * At least 1 error condition of the operation applies to the page.
	 *
	 * @param conditions the paths of the error conditions, for a message
	 */
	record ConditionApplies(ConditionsResult.Applies conditions) implements PageResult {

	}

	/** The page or the evaluation of a path in it is above a limit of the run. */
	record AboveLimit() implements PageResult {

	}

	/** The page has a body that is a text, because it has no JSON media type or no correct JSON. */
	record UnknownFormat() implements PageResult {

	}

}
