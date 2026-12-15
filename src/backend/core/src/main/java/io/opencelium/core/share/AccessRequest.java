package io.opencelium.core.share;

import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.common.acl.AccessLevel;

/**
 * The body of a change of 1 ACL entry of a resource: 1 JSON object with the field {@code level}, the text of 1 access
 * level that the resource accepts or {@code none}, and 1 of 2 fields that name the subject of the entry. The field
 * {@code user} is a text with the username or the email of 1 OpenCelium user. The field {@code everyone} with the value
 * {@code true} names each OpenCelium user of the tenant, and its access level is {@code delete} or lower, so that
 * {@code admin} stays with named OpenCelium users. Any other body is no access request: a body that is not JSON, that
 * has more or other fields, that repeats a field, or that has text after the JSON value, a field {@code user} that is
 * not a text or that is empty, a field {@code everyone} that is not {@code true}, a field {@code level} with another
 * value, also an access level that the resource does not accept or an access level in upper case, a body with the 2
 * fields {@code user} and {@code everyone}, and {@code everyone} with {@code admin}.
 * <p>
 * The text of the request shows no username and no email, because a log line can show it.
 *
 * @param user     the username or the email of 1 OpenCelium user, as the body gives it; {@code null} for a request for
 *                 each OpenCelium user of the tenant
 * @param everyone {@code true} for a request for each OpenCelium user of the tenant
 * @param level    the new access level of the ACL entry; empty for {@code none}, which removes the ACL entry
 */
record AccessRequest(String user, boolean everyone, Optional<AccessLevel> level) {

	/**
	 * The largest body that the reader reads. A body with a username or an email is far smaller, and the limit keeps a
	 * body of any length from filling the memory.
	 */
	static final int MAX_BODY_BYTES = 16 * 1024;

	/**
	 * The highest access level of the ACL entry for each OpenCelium user of the tenant. A higher access level stays
	 * with named OpenCelium users, so that an entry for each OpenCelium user never gives the access to the ACL entries.
	 */
	static final AccessLevel HIGHEST_EVERYONE_LEVEL = AccessLevel.DELETE;

	private static final String USER = "user";

	private static final String EVERYONE = "everyone";

	private static final String LEVEL = "level";

	private static final JsonMapper JSON = JsonMapper.builder()
		.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
		.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
		.build();

	/**
	 * The texts of the field {@code level}, each with the access level that it gives. The texts are in lower case only.
	 */
	private enum LevelText {

		VIEW("view", Optional.of(AccessLevel.VIEW)), EXECUTE("execute", Optional.of(AccessLevel.EXECUTE)),
		EDIT("edit", Optional.of(AccessLevel.EDIT)), DELETE("delete", Optional.of(AccessLevel.DELETE)),
		ADMIN("admin", Optional.of(AccessLevel.ADMIN)), NONE("none", Optional.empty());

		private final String text;

		private final Optional<AccessLevel> level;

		LevelText(String text, Optional<AccessLevel> level) {
			this.text = text;
			this.level = level;
		}

		/** @return the text of the field with the access level; nothing for a level that the resource does not accept */
		static Optional<LevelText> of(String text, Set<AccessLevel> accepted) {
			for (LevelText each : values()) {
				if (each.text.equals(text) && each.level.map(accepted::contains).orElse(true)) {
					return Optional.of(each);
				}
			}
			return Optional.empty();
		}

	}

	/**
	 * @throws IllegalArgumentException when the request names both a user and each OpenCelium user, or neither of them,
	 *                                  when the user is empty, or when the access level for each OpenCelium user is
	 *                                  above {@code delete}, so that code that makes a request has the same limit as the
	 *                                  reader
	 */
	AccessRequest {
		Objects.requireNonNull(level, "level");
		if (everyone == (user != null)) {
			throw new IllegalArgumentException(
					"An access request names a username or an email, or each OpenCelium user, not both.");
		}
		if (user != null && user.isEmpty()) {
			throw new IllegalArgumentException("An access request names a username or an email.");
		}
		if (everyone && !permittedForEveryone(level)) {
			throw new IllegalArgumentException("The access level for each OpenCelium user is "
					+ HIGHEST_EVERYONE_LEVEL.name().toLowerCase(Locale.ROOT) + " or lower.");
		}
	}

	/**
	 * @param body     the body of the request
	 * @param accepted the access levels that an ACL entry of the resource can have
	 * @return the access request; nothing when the body is no access request, also when it is longer than
	 *         {@value #MAX_BODY_BYTES} bytes
	 * @throws IOException when the stream cannot be read
	 */
	static Optional<AccessRequest> read(InputStream body, Set<AccessLevel> accepted) throws IOException {
		byte[] json = body.readNBytes(MAX_BODY_BYTES + 1);
		if (json.length > MAX_BODY_BYTES) {
			return Optional.empty();
		}
		try {
			return of(JSON.readTree(json), accepted);
		}
		catch (JacksonException notJson) {
			return Optional.empty();
		}
	}

	private static Optional<AccessRequest> of(JsonNode body, Set<AccessLevel> accepted) {
		if (!body.isObject() || body.size() != 2) {
			return Optional.empty();
		}
		JsonNode level = body.get(LEVEL);
		if (level == null || !level.isString()) {
			return Optional.empty();
		}
		return LevelText.of(level.stringValue(), accepted).flatMap(text -> subjectOf(body, text.level));
	}

	/**
	 * The body has 2 fields, and 1 of them is the field {@code level}, so the other field is the subject or the body is
	 * no request.
	 */
	private static Optional<AccessRequest> subjectOf(JsonNode body, Optional<AccessLevel> level) {
		JsonNode user = body.get(USER);
		if (user != null) {
			return user.isString() && !user.stringValue().isEmpty()
					? Optional.of(new AccessRequest(user.stringValue(), false, level)) : Optional.empty();
		}
		JsonNode everyone = body.get(EVERYONE);
		return everyone != null && everyone.isBoolean() && everyone.booleanValue() && permittedForEveryone(level)
				? Optional.of(ofEveryone(level)) : Optional.empty();
	}

	/** The reader and the factory share 1 rule. */
	private static boolean permittedForEveryone(Optional<AccessLevel> level) {
		return level.isEmpty() || HIGHEST_EVERYONE_LEVEL.contains(level.get());
	}

	/**
	 * @param level the new access level of the ACL entry for each OpenCelium user of the tenant; empty for
	 *              {@code none}, which removes that ACL entry
	 * @return the request for the ACL entry for each OpenCelium user of the tenant
	 * @throws IllegalArgumentException when the level is {@code admin}, so that code that makes a request has the same
	 *                                  limit as the reader
	 */
	static AccessRequest ofEveryone(Optional<AccessLevel> level) {
		return new AccessRequest(null, true, level);
	}

	/** Without the username or the email: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "AccessRequest[everyone=" + everyone + ", level=" + level + "]";
	}

}
