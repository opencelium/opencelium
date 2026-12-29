package io.opencelium.core.share;

/** An access level that is too low is no result: it leaves as an access-denied exception. */
public sealed interface ShareResult {

	/** The entry is as the request says, also when it was so before. */
	record Shared(AccessView view) implements ShareResult {

	}

	/** The request changed nothing. */
	record Refused(ShareError error) implements ShareResult {

	}

	/**
	 * No resource of the current tenant has the key, or the sender has no access level on it, also after another change
	 * removed its ACL entry.
	 */
	record NotFound() implements ShareResult {

	}

}
