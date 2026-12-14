package io.opencelium.core.invoker.access;

import io.opencelium.core.invoker.shared.InvokerError;

/**
 * The result of a request that sets or removes 1 ACL entry of an invoker. A refusal of the access control, an access
 * level that is too low, is no result: it leaves as an exception, and the access-denied handler answers it.
 */
sealed interface ShareResult {

	/**
	 * The request is valid and the entry is as the request says, also when it was so before.
	 *
	 * @param view the owner and the ACL entries after the request, with usernames
	 */
	record Shared(AccessView view) implements ShareResult {

	}

	/**
	 * The request changed nothing, because it breaks a condition that has its own error response, for example an unknown
	 * invoker key or an unknown user.
	 *
	 * @param error the error that gives the response
	 */
	record Refused(InvokerError error) implements ShareResult {

	}

}
