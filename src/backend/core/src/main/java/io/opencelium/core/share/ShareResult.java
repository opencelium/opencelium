package io.opencelium.core.share;

/**
 * The result of a request that sets or removes 1 ACL entry of a resource. A refusal of the access control, an access
 * level that is too low, is no result: it leaves as an exception, and the access-denied handler answers it.
 */
public sealed interface ShareResult {

	/**
	 * The request is valid and the entry is as the request says, also when it was so before.
	 *
	 * @param view the owner and the ACL entries after the request, with usernames
	 */
	record Shared(AccessView view) implements ShareResult {

	}

	/**
	 * The request changed nothing, because it breaks a condition that has its own error response, for example an
	 * unknown user.
	 *
	 * @param error the error that gives the response
	 */
	record Refused(ShareError error) implements ShareResult {

	}

	/**
	 * No resource of the current tenant has the key, or the sender has no access level on it, also after another change
	 * removed its ACL entry. The feature of the resource gives its error of an unknown key.
	 */
	record NotFound() implements ShareResult {

	}

}
