package io.opencelium.core.icon;

import java.util.Optional;

/**
 * The access rule of the icons of 1 kind of subject. The feature of the kind implements it, because only that feature
 * knows its subjects and their access rule. Core has exactly 1 implementation for each kind.
 */
public interface IconAccess {

	IconKind kind();

	/**
	 * Gives the ID of the subject when the user can do the operation on it in the current tenant.
	 *
	 * @param id the text in the path of the request; it can differ from the ID of the subject, for example {@code me}
	 * @return empty when the tenant has no such subject or when the user has no access to it, so that the endpoint
	 *         answers as for a subject without an icon
	 * @throws org.springframework.security.access.AccessDeniedException when the access of the user is too low for the
	 *                                                                   operation
	 * @throws org.springframework.security.core.AuthenticationException when the user was deleted after the login and
	 *                                                                   the kind refuses such a sender
	 */
	Optional<String> subjectOf(String userId, String id, IconOperation operation);

}
