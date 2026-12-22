package io.opencelium.core.icon;

import java.util.Optional;

/**
 * The access rule of the icons of 1 kind of subject. The feature of the kind implements it, because only that feature
 * knows its subjects and their access rule. Core has exactly 1 implementation for each kind.
 */
public interface IconAccess {

	/** @return the kind of the subjects whose access rule this implementation gives */
	IconKind kind();

	/**
	 * The subject of a request, for an operation of the OpenCelium user who sends the request, in the current tenant.
	 *
	 * @param userId    the ID of the OpenCelium user who sends the request
	 * @param id        the ID of the subject in the path of the request
	 * @param operation the read or the change of the icon
	 * @return the ID of the subject; nothing when the current tenant has no such subject or when the OpenCelium user
	 *         has no access to it, so that the endpoint answers as for a subject without an icon
	 * @throws org.springframework.security.access.AccessDeniedException when the access of the OpenCelium user is too
	 *                                                                   low for the operation; the access control
	 *                                                                   refuses it, and the access-denied handler
	 *                                                                   writes the response
	 * @throws org.springframework.security.core.AuthenticationException when the OpenCelium user was deleted after its
	 *                                                                   login and the kind refuses such a sender; the
	 *                                                                   security filter chain answers it as a request
	 *                                                                   without a valid token
	 */
	Optional<String> subjectOf(String userId, String id, IconOperation operation);

}
