package io.opencelium.core.connector.edit;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The body of the delete of a list of connectors is {@code {"keys": [...]}} with 1 to {@value #MAX_KEYS} connector
 * keys. Each other body is no delete request: a body that is not JSON, an empty body, a JSON value other than 1
 * object, a body with another or 1 more field, a body with a field 2 times or with text after the JSON value, a list
 * without a key or with more than {@value #MAX_KEYS} keys, and a key that is not a text. A body that names a connector
 * key 2 times is a delete request. A delete request that code makes has the same limits on the number of keys.
 */
class DeleteRequestTest {

	/** The largest number of connector keys of 1 delete. */
	private static final int MAX_KEYS = 100;

	@Test
	void readGivesTheKeyWhenTheBodyHasOneKey() {
		Optional<DeleteRequest> request = DeleteRequest.read(body("{\"keys\": [\"6f1c2a\"]}"));

		assertThat(request).as("the delete request").isPresent();
		assertThat(request.get().keys()).as("the connector keys").containsExactly("6f1c2a");
	}

	@Test
	void readGivesEachKeyInTheOrderOfTheBodyWhenTheBodyHasTheLargestNumberOfKeys() {
		List<String> keys = keys(MAX_KEYS);

		Optional<DeleteRequest> request = DeleteRequest.read(body(keysBody(keys)));

		assertThat(request).as("the delete request").isPresent();
		assertThat(request.get().keys()).as("the connector keys").containsExactlyElementsOf(keys);
	}

	@Test
	void readGivesADeleteRequestOfTheKeyWhenTheBodyNamesTheKeyTwoTimes() {
		Optional<DeleteRequest> request = DeleteRequest.read(body("{\"keys\": [\"6f1c2a\", \"6f1c2a\"]}"));

		assertThat(request).as("the delete request").isPresent();
		assertThat(request.get().keys()).as("the connector keys").containsOnly("6f1c2a");
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("invalidBodies")
	void readGivesNothingWhenTheBodyIsNotAListOfOneTo100Keys(String description, String body) {
		assertThat(DeleteRequest.read(body(body))).as(description).isEmpty();
	}

	static Stream<Arguments> invalidBodies() {
		return Stream.of(arguments("an empty object", "{}"), arguments("no connector key", "{\"keys\": []}"),
				arguments((MAX_KEYS + 1) + " connector keys", keysBody(keys(MAX_KEYS + 1))),
				arguments("the field key in place of keys", "{\"key\": \"6f1c2a\"}"),
				arguments("a text that is not JSON", "keys=6f1c2a"), arguments("an empty body", ""),
				arguments("a JSON array of keys without the object", "[\"6f1c2a\"]"),
				arguments("the field keys with a text in place of a list", "{\"keys\": \"6f1c2a\"}"),
				arguments("the field keys with an object in place of a list", "{\"keys\": {\"key\": \"6f1c2a\"}}"),
				arguments("the field keys with null", "{\"keys\": null}"),
				arguments("a key that is a number", "{\"keys\": [42]}"),
				arguments("a second key that is a number", "{\"keys\": [\"6f1c2a\", 42]}"),
				arguments("a key that is null", "{\"keys\": [null]}"),
				arguments("a key that is a JSON array", "{\"keys\": [[\"6f1c2a\"]]}"),
				arguments("the field keys 2 times", "{\"keys\": [\"6f1c2a\"], \"keys\": [\"9b3e07\"]}"),
				arguments("a second JSON value after the body", "{\"keys\": [\"6f1c2a\"]} {}"),
				arguments("the field keys and an unknown field", "{\"keys\": [\"6f1c2a\"], \"extra\": 1}"));
	}

	@Test
	void newDeleteRequestThrowsIllegalArgumentExceptionWhenItHasNoKey() {
		assertThatIllegalArgumentException().isThrownBy(() -> new DeleteRequest(List.of()));
	}

	@Test
	void newDeleteRequestThrowsIllegalArgumentExceptionWhenItHasOneKeyMoreThanTheLargestNumber() {
		List<String> keys = keys(MAX_KEYS + 1);

		assertThatIllegalArgumentException().isThrownBy(() -> new DeleteRequest(keys));
	}

	private static byte[] body(String text) {
		return text.getBytes(StandardCharsets.UTF_8);
	}

	/** The body {@code {"keys": [...]}} with the keys; the keys must need no JSON escape. */
	private static String keysBody(List<String> keys) {
		return keys.stream().map(key -> "\"" + key + "\"").collect(Collectors.joining(", ", "{\"keys\": [", "]}"));
	}

	/** Different connector keys in the order of their numbers. */
	private static List<String> keys(int count) {
		return IntStream.rangeClosed(1, count).mapToObj(number -> "key-" + number).toList();
	}

}
