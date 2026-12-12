package io.opencelium.core.invoker.access;

import java.io.IOException;
import java.io.InputStream;
import java.util.Optional;

import io.opencelium.common.acl.AccessLevel;

/**
 * The body of a change of 1 ACL entry of an invoker: 1 JSON object with the field {@code user}, a text, and the field
 * {@code level}, 1 of the texts {@code view}, {@code edit}, {@code delete}, {@code admin} and {@code none}. Any other
 * body is no access request: a body that is not JSON, that has more or other fields, that repeats a field, or that has
 * text after the JSON value, a field {@code user} that is not a text or that is empty, a field {@code level} with
 * another value, also an access level in upper case, and a body with the 2 fields {@code user} and {@code everyone}.
 *
 * @param user  the username or the email of 1 OpenCelium user, as the body gives it
 * @param level the new access level of the ACL entry; empty for {@code none}, which removes the ACL entry
 */
record AccessRequest(String user, Optional<AccessLevel> level) {

	/**
	 * The largest body that the reader reads. A body with a username or an email is far smaller, and the limit keeps a
	 * body of any length from filling the memory.
	 */
	static final int MAX_BODY_BYTES = 16 * 1024;

	/**
	 * @param body the body of the request
	 * @return the access request; nothing when the body is no access request, also when it is longer than
	 *         {@value #MAX_BODY_BYTES} bytes
	 * @throws IOException when the stream cannot be read
	 */
	static Optional<AccessRequest> read(InputStream body) throws IOException {
		throw new UnsupportedOperationException();
	}

}
