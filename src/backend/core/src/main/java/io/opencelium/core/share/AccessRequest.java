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

record AccessRequest(String user, boolean everyone, Optional<AccessLevel> level) {

	/** The limit keeps a body of any length from filling the memory. */
	static final int MAX_BODY_BYTES = 16 * 1024;

	/** With {@code admin}, each OpenCelium user of the tenant could change the ACL entries. */
	static final AccessLevel HIGHEST_EVERYONE_LEVEL = AccessLevel.DELETE;

	private static final String USER = "user";

	private static final String EVERYONE = "everyone";

	private static final String LEVEL = "level";

	private static final JsonMapper JSON = JsonMapper.builder()
		.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
		.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
		.build();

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

		static Optional<LevelText> of(String text, Set<AccessLevel> accepted) {
			for (LevelText each : values()) {
				if (each.text.equals(text) && each.level.map(accepted::contains).orElse(true)) {
					return Optional.of(each);
				}
			}
			return Optional.empty();
		}

	}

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

	private static boolean permittedForEveryone(Optional<AccessLevel> level) {
		return level.isEmpty() || HIGHEST_EVERYONE_LEVEL.contains(level.get());
	}

	static AccessRequest ofEveryone(Optional<AccessLevel> level) {
		return new AccessRequest(null, true, level);
	}

	/** Without the username or the email: a log line can show this text. */
	@Override
	public String toString() {
		return "AccessRequest[everyone=" + everyone + ", level=" + level + "]";
	}

}
