package io.opencelium.core.variables.store;

import java.time.Duration;

import io.opencelium.core.auth.UserPrincipal;

/** The places for the lists of the global variables: each OpenCelium user has 1. */
class ListPlaces {

	ListPlaces() {
	}

	ListPlaces(Duration maxWait) {
	}

	boolean take(UserPrincipal user) {
		return true;
	}

	void giveBack(UserPrincipal user) {
	}

	/** @return {@code true} when no request has a place or waits for one */
	boolean isEmpty() {
		return true;
	}

}
