package io.opencelium.core.config;

/** The requests that wait come on top of {@code requestsOfAllUsers}, and each of them holds its request thread. */
public record LineLimits(int requestsOfAUser, int waitingRequestsOfAUser, int requestsOfAllUsers) {

	public static LineLimits oneRequestOfAUser(int waitingRequests) {
		return new LineLimits(1, waitingRequests, Integer.MAX_VALUE);
	}

}
