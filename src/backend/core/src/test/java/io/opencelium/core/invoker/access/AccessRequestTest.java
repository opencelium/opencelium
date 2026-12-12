package io.opencelium.core.invoker.access;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.common.acl.AccessLevel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The body of a change of 1 ACL entry is {@code {"user": ..., "level": ...}} or {@code {"everyone": true, "level":
 * ...}}. The field {@code user} holds the username or the email of 1 OpenCelium user, and the reader keeps the text as
 * the body gives it, because the username is case-sensitive. The field {@code everyone} with the value {@code true}
 * names each OpenCelium user of the tenant. The field {@code level} holds 1 access level of an invoker, {@code view},
 * {@code edit}, {@code delete} or {@code admin}, or {@code none}, which removes the ACL entry; for {@code everyone} the
 * highest access level is {@code delete}, so that {@code admin} stays with named OpenCelium users. Each other body is
 * no access request: a body that is not JSON or not 1 JSON object, a body without 1 of the 2 fields, with another or 1
 * more field, with a field 2 times or with text after the JSON value, a field {@code user} that is not a text or that
 * is empty, a field {@code everyone} that is not {@code true}, a field {@code level} with another value, also
 * {@code execute}, which an invoker does not have, and an access level in upper case, a body with {@code user} and
 * {@code everyone}, and {@code everyone} with {@code admin}. The reader reads a body of up to
 * {@link AccessRequest#MAX_BODY_BYTES} bytes, and a longer body is no access request.
 */
class AccessRequestTest {

	@ParameterizedTest(name = "{0}")
	@MethodSource("accessLevels")
	void readGivesTheUserAndTheAccessLevelWhenTheLevelIsAnAccessLevelOfAnInvoker(String level, AccessLevel expected)
			throws IOException {
		Optional<AccessRequest> request = AccessRequest.read(body("{\"user\": \"ben\", \"level\": \"" + level + "\"}"));

		assertUserRequest(request, "ben", Optional.of(expected));
	}

	static Stream<Arguments> accessLevels() {
		return Stream.of(arguments("view", AccessLevel.VIEW), arguments("edit", AccessLevel.EDIT),
				arguments("delete", AccessLevel.DELETE), arguments("admin", AccessLevel.ADMIN));
	}

	@Test
	void readGivesTheUserAndNoAccessLevelWhenTheLevelIsNone() throws IOException {
		Optional<AccessRequest> request = AccessRequest
			.read(body("{\"user\": \"ben@acme.com\", \"level\": \"none\"}"));

		assertUserRequest(request, "ben@acme.com", Optional.empty());
	}

	@Test
	void readKeepsTheUserAsTheBodyGivesItWhenTheUserHasUpperCaseLetters() throws IOException {
		Optional<AccessRequest> request = AccessRequest
			.read(body("{\"user\": \"Ben.Miller@Acme.COM\", \"level\": \"edit\"}"));

		assertUserRequest(request, "Ben.Miller@Acme.COM", Optional.of(AccessLevel.EDIT));
	}

	@Test
	void readGivesTheAccessRequestWhenTheLevelComesBeforeTheUser() throws IOException {
		Optional<AccessRequest> request = AccessRequest.read(body("{\"level\": \"view\", \"user\": \"ben\"}"));

		assertUserRequest(request, "ben", Optional.of(AccessLevel.VIEW));
	}

	@Test
	void readGivesTheAccessRequestWhenTheBodyHasTheLargestSizeThatTheReaderReads() throws IOException {
		String body = bodyOfSize(AccessRequest.MAX_BODY_BYTES);
		assertThat(body.getBytes(StandardCharsets.UTF_8)).as("the body").hasSize(AccessRequest.MAX_BODY_BYTES);

		Optional<AccessRequest> request = AccessRequest.read(body(body));

		assertUserRequest(request, "ben", Optional.of(AccessLevel.VIEW));
	}

	@Test
	void readGivesNothingWhenTheBodyIsOneByteLargerThanTheLargestSizeThatTheReaderReads() throws IOException {
		String body = bodyOfSize(AccessRequest.MAX_BODY_BYTES + 1);
		assertThat(body.getBytes(StandardCharsets.UTF_8)).as("the body").hasSize(AccessRequest.MAX_BODY_BYTES + 1);

		assertThat(AccessRequest.read(body(body))).as("the access request").isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("invalidBodies")
	void readGivesNothingWhenTheBodyIsNotOneUserAndOneLevel(String description, String body) throws IOException {
		assertThat(AccessRequest.read(body(body))).as(description).isEmpty();
	}

	static Stream<Arguments> invalidBodies() {
		return Stream.of(arguments("an empty object", "{}"), arguments("an empty body", ""),
				arguments("a text that is not JSON", "user=ben&level=view"),
				arguments("a JSON array with the object", "[{\"user\": \"ben\", \"level\": \"view\"}]"),
				arguments("no field level", "{\"user\": \"ben\"}"),
				arguments("no field user", "{\"level\": \"view\"}"),
				arguments("the level execute, which an invoker does not have",
						"{\"user\": \"ben\", \"level\": \"execute\"}"),
				arguments("a level that is no access level", "{\"user\": \"ben\", \"level\": \"owner\"}"),
				arguments("a level in upper case", "{\"user\": \"ben\", \"level\": \"VIEW\"}"),
				arguments("a level that is null", "{\"user\": \"ben\", \"level\": null}"),
				arguments("a level that is a number", "{\"user\": \"ben\", \"level\": 1}"),
				arguments("a user that is null", "{\"user\": null, \"level\": \"view\"}"),
				arguments("a user that is an empty text", "{\"user\": \"\", \"level\": \"view\"}"),
				arguments("a user that is a number", "{\"user\": 42, \"level\": \"view\"}"),
				arguments("a user that is a list", "{\"user\": [\"ben\"], \"level\": \"view\"}"),
				arguments("the field user and the field everyone",
						"{\"user\": \"ben\", \"everyone\": true, \"level\": \"view\"}"),
				arguments("the field user 2 times", "{\"user\": \"ben\", \"user\": \"carl\", \"level\": \"view\"}"),
				arguments("the field level 2 times", "{\"user\": \"ben\", \"level\": \"view\", \"level\": \"admin\"}"),
				arguments("a second JSON value after the body", "{\"user\": \"ben\", \"level\": \"view\"} {}"),
				arguments("an unknown field", "{\"user\": \"ben\", \"level\": \"view\", \"extra\": 1}"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("accessLevelsForEveryone")
	void readGivesARequestForEveryoneWithTheAccessLevelWhenTheBodyIsForEveryone(String level, AccessLevel expected)
			throws IOException {
		Optional<AccessRequest> request = AccessRequest
			.read(body("{\"everyone\": true, \"level\": \"" + level + "\"}"));

		assertThat(request).as("the access request").contains(AccessRequest.ofEveryone(Optional.of(expected)));
	}

	static Stream<Arguments> accessLevelsForEveryone() {
		return Stream.of(arguments("view", AccessLevel.VIEW), arguments("edit", AccessLevel.EDIT),
				arguments("delete", AccessLevel.DELETE));
	}

	@Test
	void readGivesARequestForEveryoneWithoutAnAccessLevelWhenTheLevelIsNone() throws IOException {
		Optional<AccessRequest> request = AccessRequest.read(body("{\"everyone\": true, \"level\": \"none\"}"));

		assertThat(request).as("the access request").contains(AccessRequest.ofEveryone(Optional.empty()));
	}

	@Test
	void readGivesARequestForEveryoneWhenTheLevelComesBeforeEveryone() throws IOException {
		Optional<AccessRequest> request = AccessRequest.read(body("{\"level\": \"edit\", \"everyone\": true}"));

		assertThat(request).as("the access request")
			.contains(AccessRequest.ofEveryone(Optional.of(AccessLevel.EDIT)));
	}

	/**
	 * The highest access level for each OpenCelium user of the tenant is {@code delete}, so that {@code admin} stays
	 * with named OpenCelium users: the reader accepts {@code delete} and refuses {@code admin} for {@code everyone}.
	 */
	@Test
	void readGivesNothingForAdminButARequestForDeleteWhenTheBodyIsForEveryone() throws IOException {
		Optional<AccessRequest> delete = AccessRequest.read(body("{\"everyone\": true, \"level\": \"delete\"}"));
		Optional<AccessRequest> admin = AccessRequest.read(body("{\"everyone\": true, \"level\": \"admin\"}"));

		assertThat(delete).as("the access request for everyone with delete")
			.contains(AccessRequest.ofEveryone(Optional.of(AccessLevel.DELETE)));
		assertThat(admin).as("the access request for everyone with admin").isEmpty();
	}

	/** The same limit as the reader, for code that makes a request for each OpenCelium user of the tenant. */
	@Test
	void ofEveryoneThrowsIllegalArgumentExceptionWhenTheLevelIsAdmin() {
		assertThatExceptionOfType(IllegalArgumentException.class).as("a request for everyone with admin")
			.isThrownBy(() -> AccessRequest.ofEveryone(Optional.of(AccessLevel.ADMIN)));
	}

	/**
	 * The valid body for everyone comes first, so that each case shows that the reader refuses the other form, and not
	 * each body with the field {@code everyone}.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("invalidBodiesForEveryone")
	void readGivesNothingWhenTheBodyForEveryoneHasAnotherForm(String description, String body) throws IOException {
		Optional<AccessRequest> valid = AccessRequest.read(body("{\"everyone\": true, \"level\": \"view\"}"));

		assertThat(valid).as("the access request of the valid body for everyone")
			.contains(AccessRequest.ofEveryone(Optional.of(AccessLevel.VIEW)));
		assertThat(AccessRequest.read(body(body))).as(description).isEmpty();
	}

	static Stream<Arguments> invalidBodiesForEveryone() {
		return Stream.of(arguments("everyone that is false", "{\"everyone\": false, \"level\": \"view\"}"),
				arguments("everyone that is the text true", "{\"everyone\": \"true\", \"level\": \"view\"}"),
				arguments("everyone that is a number", "{\"everyone\": 1, \"level\": \"view\"}"),
				arguments("everyone that is null", "{\"everyone\": null, \"level\": \"view\"}"),
				arguments("no field level", "{\"everyone\": true}"),
				arguments("the level execute, which an invoker does not have",
						"{\"everyone\": true, \"level\": \"execute\"}"),
				arguments("a level in upper case", "{\"everyone\": true, \"level\": \"VIEW\"}"),
				arguments("a level that is null", "{\"everyone\": true, \"level\": null}"),
				arguments("a field user that is null next to everyone",
						"{\"user\": null, \"everyone\": true, \"level\": \"view\"}"),
				arguments("the field everyone 2 times",
						"{\"everyone\": true, \"everyone\": true, \"level\": \"view\"}"),
				arguments("an unknown field", "{\"everyone\": true, \"level\": \"view\", \"extra\": 1}"));
	}

	/**
	 * The request names the OpenCelium user and the access level. The test reads the 2 values, so that a request with
	 * more values keeps this form.
	 */
	private static void assertUserRequest(Optional<AccessRequest> request, String user, Optional<AccessLevel> level) {
		assertThat(request).as("the access request").isPresent();
		assertThat(request.get().user()).as("the user of the access request").isEqualTo(user);
		assertThat(request.get().level()).as("the access level of the access request").isEqualTo(level);
	}

	private static ByteArrayInputStream body(String text) {
		return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
	}

	/**
	 * The body {@code {"user": "ben", "level": "view"}} with spaces before its last character, so that it has exactly the
	 * number of bytes. The body is ASCII, so 1 character is 1 byte.
	 */
	private static String bodyOfSize(int bytes) {
		String start = "{\"user\": \"ben\", \"level\": \"view\"";
		String end = "}";
		return start + " ".repeat(bytes - start.length() - end.length()) + end;
	}

}
