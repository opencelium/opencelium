package io.opencelium.core.share;

public sealed interface ShareResult {

	record Shared(AccessView view) implements ShareResult {

	}

	record Refused(ShareError error) implements ShareResult {

	}

	/** The same result for an unknown key and for no access: the sender must not tell the 2 cases apart. */
	record NotFound() implements ShareResult {

	}

}
