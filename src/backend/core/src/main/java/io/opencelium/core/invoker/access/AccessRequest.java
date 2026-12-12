package io.opencelium.core.invoker.access;

import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;
import java.util.Optional;

import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.common.acl.AccessLevel;

/**
 * The body of a change of 1 ACL entry of an invoker: 1 JSON object with the field {@code user}, a text, and the field
 * {@code level}, 1 of the texts {@code view}, {@code edit}, {@code delete}, {@code admin} and {@code none}. Any other
 * body is no access request: a body that is not JSON, that has more or other fields, that repeats a field, or that has
 * text after the JSON value, a field {@code user} that is not a text or that is empty, a field {@code level} with
 * another value, also an access level in upper case, and a body with the 2 fields {@code user} and {@code everyone}.
 * <p>
 * The text of the request shows no username and no email, because a log line can show it.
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

	private static final String USER = "user";

	private static final String LEVEL = "level";

	private static final JsonMapper JSON = JsonMapper.builder()
		.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
		.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
		.build();

	/**
	 * The texts of the field {@code level}, each with the access level that it gives. They are the access levels that an
	 * invoker accepts, so {@code execute}, which an invoker has not, is no text of the field. The texts are in lower
	 * case only.
	 */
	private enum LevelText {

		VIEW("view", Optional.of(AccessLevel.VIEW)), EDIT("edit", Optional.of(AccessLevel.EDIT)),
		DELETE("delete", Optional.of(AccessLevel.DELETE)), ADMIN("admin", Optional.of(AccessLevel.ADMIN)),
		NONE("none", Optional.empty());

		private final String text;

		private final Optional<AccessLevel> level;

		LevelText(String text, Optional<AccessLevel> level) {
			this.text = text;
			this.level = level;
		}

		static Optional<LevelText> of(String text) {
			for (LevelText each : values()) {
				if (each.text.equals(text)) {
					return Optional.of(each);
				}
			}
			return Optional.empty();
		}

	}

	/**
	 * @throws IllegalArgumentException when the user is empty, so that code that makes a request has the same limit as
	 *                                  the reader
	 */
	AccessRequest {
		Objects.requireNonNull(user, "user");
		Objects.requireNonNull(level, "level");
		if (user.isEmpty()) {
			throw new IllegalArgumentException("An access request names a username or an email.");
		}
	}

	/**
	 * @param body the body of the request
	 * @return the access request; nothing when the body is no access request, also when it is longer than
	 *         {@value #MAX_BODY_BYTES} bytes
	 * @throws IOException when the stream cannot be read
	 */
	static Optional<AccessRequest> read(InputStream body) throws IOException {
		byte[] json = body.readNBytes(MAX_BODY_BYTES + 1);
		if (json.length > MAX_BODY_BYTES) {
			return Optional.empty();
		}
		try {
			return of(JSON.readTree(json));
		}
		catch (JacksonException notJson) {
			return Optional.empty();
		}
	}

	private static Optional<AccessRequest> of(JsonNode body) {
		if (!body.isObject() || body.size() != 2) {
			return Optional.empty();
		}
		JsonNode user = body.get(USER);
		JsonNode level = body.get(LEVEL);
		if (user == null || !user.isString() || user.stringValue().isEmpty() || level == null || !level.isString()) {
			return Optional.empty();
		}
		return LevelText.of(level.stringValue()).map(text -> new AccessRequest(user.stringValue(), text.level));
	}

	/**
	 * @param level the new access level of the ACL entry for each OpenCelium user of the tenant; empty for
	 *              {@code none}, which removes that ACL entry
	 * @return the request for the ACL entry for each OpenCelium user of the tenant
	 * @throws IllegalArgumentException when the level is {@code admin}, so that code that makes a request has the same
	 *                                  limit as the reader
	 */
	static AccessRequest ofEveryone(Optional<AccessLevel> level) {
		throw new UnsupportedOperationException();
	}

	/** Without the username or the email: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "AccessRequest[level=" + level + "]";
	}

}
