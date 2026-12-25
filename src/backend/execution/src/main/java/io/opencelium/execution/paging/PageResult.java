package io.opencelium.execution.paging;

import io.opencelium.execution.path.ConditionsResult;
import io.opencelium.execution.path.ReceivedResponse;

/** What the response of 1 page of a list gives. */
public sealed interface PageResult {

	/**
	 * The page is not the last one.
	 *
	 * @param number the value of the target in the request of the next page
	 */
	record Next(long number) implements PageResult {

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
