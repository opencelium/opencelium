package io.opencelium.core.auth;

import java.time.Duration;

/** The places of 1 line: each OpenCelium user has 1. */
final class UserPlaces {

	UserPlaces(int maxWaitingRequests) {
	}

	UserPlaces(int maxWaitingRequests, Duration maxWait) {
	}

	boolean take(UserPrincipal principal) {
		return true;
	}

	void giveBack(UserPrincipal principal) {
	}

	boolean isEmpty() {
		return true;
	}

}
