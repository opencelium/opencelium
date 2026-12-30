package io.opencelium.core.trigger.webhook;

import java.util.Arrays;
import java.util.Optional;
import java.util.Set;

/// The API and the stored webhooks hold these texts.
enum CallForm {

	LINK_AND_KEY("link-and-key", Set.of(AccessKeyPlace.HEADER)),

	LINK_ONLY("link-only", Set.of(AccessKeyPlace.HEADER, AccessKeyPlace.LINK)),

	SIGNED("signed", Set.of());

	private final String text;

	private final Set<AccessKeyPlace> places;

	CallForm(String text, Set<AccessKeyPlace> places) {
		this.text = text;
		this.places = places;
	}

	static Optional<CallForm> of(String text) {
		return Arrays.stream(values()).filter(callForm -> callForm.text.equals(text)).findFirst();
	}

	String text() {
		return text;
	}

	boolean permits(AccessKeyPlace place) {
		return places.contains(place);
	}

}
