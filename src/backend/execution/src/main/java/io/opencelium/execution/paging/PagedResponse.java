package io.opencelium.execution.paging;

import io.opencelium.common.invoker.Operation;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.path.ReceivedResponse;

/**
 * Makes 1 response from the pages of a list, for 1 execution of an operation with a pagination. It reads each page, and
 * it tells the value for the request of the next page. It sends nothing.
 */
public final class PagedResponse {

	/**
	 * @param operation   the operation of the invoker, with a pagination of the paging kind {@code offset} or
	 *                    {@code page}, and with the error conditions of its responses
	 * @param start       the value of the target in the request of the first page
	 * @param limits      the limits of the run
	 * @param evaluations evaluate the paths of the operation in each page
	 */
	public PagedResponse(Operation operation, long start, PathLimits limits, EvaluationThreads evaluations) {
		throw new UnsupportedOperationException("The paging has no implementation.");
	}

	/**
	 * @param page the full response of the next page, with a status code {@code 2XX}; the caller gives the pages in
	 *             their order
	 * @return what the page gives; after another result than {@link PageResult.Next}, the caller gives no page
	 */
	public PageResult add(ReceivedResponse page) {
		throw new UnsupportedOperationException("The paging has no implementation.");
	}

}
