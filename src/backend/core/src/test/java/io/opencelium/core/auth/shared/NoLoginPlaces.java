package io.opencelium.core.auth.shared;

import java.time.Duration;

/** Places of which none is ever free: each login that asks for one is busy at once. */
public final class NoLoginPlaces {

	private NoLoginPlaces() {
	}

	public static LoginPlaces create() {
		return new LoginPlaces(0, 0, Duration.ZERO);
	}

}
