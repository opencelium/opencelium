package io.opencelium.core.user;

import org.springframework.modulith.NamedInterface;

/**
 * The result of the lookup of 1 OpenCelium user of the current tenant by a text that is its username or its email. It
 * holds the user ID and nothing else of the user, so that no email, role or password hash reaches the feature that
 * asks. The name {@code user::username-lookup} opens this type and each of its results to such a feature.
 */
@NamedInterface(name = "username-lookup", propagate = false)
public sealed interface UserIdMatch {

	/**
	 * 1 OpenCelium user of the current tenant has the text as its username or as its email.
	 *
	 * @param userId the ID of the OpenCelium user
	 */
	@NamedInterface(name = "username-lookup", propagate = false)
	record Found(String userId) implements UserIdMatch {

	}

	/** No OpenCelium user of the current tenant has the text as its username or as its email. */
	@NamedInterface(name = "username-lookup", propagate = false)
	record Unknown() implements UserIdMatch {

	}

	/** The text is the username of 1 OpenCelium user of the current tenant and the email of another. */
	@NamedInterface(name = "username-lookup", propagate = false)
	record Ambiguous() implements UserIdMatch {

	}

}
