package io.opencelium.core.config;

/**
 * The limits of 1 line of requests in this process.
 *
 * @param requestsOfAUser        how many requests core handles at the same time for 1 OpenCelium user
 * @param waitingRequestsOfAUser how many more requests of 1 user can wait at the same time; the next one is refused at
 *                               once
 * @param requestsOfAllUsers     how many requests core handles at the same time for all users together; the next one is
 *                               refused at once. A request that waits does not count.
 */
public record LineLimits(int requestsOfAUser, int waitingRequestsOfAUser, int requestsOfAllUsers) {

	/**
	 * 1 request at a time for each user, and no limit for all users together.
	 *
	 * @param waitingRequests how many more requests of 1 user can wait at the same time
	 */
	public static LineLimits oneRequestOfAUser(int waitingRequests) {
		return new LineLimits(1, waitingRequests, Integer.MAX_VALUE);
	}

}
