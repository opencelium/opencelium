package io.opencelium.execution.data;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.reference.WorkflowReference.Found;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * 2 references have equal keys only when they name the same data. The {@code ?} of a reference names no data. A body
 * without a path and a body with the path {@code $} are the same data, so a run keeps 1 value for the 2 references.
 * <p>
 * The order of the keys is consistent with {@code equals}, so that a hash table with many keys of 1 hash code can use
 * it.
 */
class DataKeyTest {

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|',
			value = { "{#getCI_1.rs.body.$.id} | {#getCI_1.rs.body.$.id?}", "{#getCI_1.rs.status} | {#getCI_1.rs.status?}",
					"{#loop_1.item.$.id} | {#loop_1.item.$.id?}", "{#webhook.body.$.id} | {#webhook.body.$.id?}",
					"{#global.limit} | {#global.limit?}" })
	void ofGivesEqualKeysWhenOnlyOneReferencePermitsAMissingValue(String reference, String optional) {
		assertAll(() -> assertEquals(key(reference), key(optional)),
				() -> assertEquals(0, key(reference).compareTo(key(optional))));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|',
			value = { "{#getCI_1.rs.body} | {#getCI_1.rs.body.$}", "{#getCI_1.rq.body} | {#getCI_1.rq.body.$}",
					"{#webhook.body} | {#webhook.body.$}" })
	void ofGivesEqualKeysWhenOnlyOneReferenceToTheFullBodyHasAPath(String withoutPath, String withPath) {
		assertAll(() -> assertEquals(key(withPath), key(withoutPath)),
				() -> assertEquals(0, key(withPath).compareTo(key(withoutPath))));
	}

	/** The names Aa and BB have 1 hash code. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("referencesToOtherData")
	void compareToGivesAnOrderWhenTheReferencesNameOtherData(String difference, String first, String second) {
		assertAll(() -> assertNotEquals(key(first), key(second)),
				() -> assertTrue(key(first).compareTo(key(second)) < 0, "the first key is before the second one"),
				() -> assertTrue(key(second).compareTo(key(first)) > 0, "the second key is after the first one"));
	}

	static Stream<Arguments> referencesToOtherData() {
		return Stream.of(arguments("the node", "{#getCI_1.rs.status}", "{#getCI_2.rs.status}"),
				arguments("the part", "{#getCI_1.rs.body.$.id}", "{#getCI_1.rs.header.$.id}"),
				arguments("the path", "{#getCI_1.rs.body.$.id}", "{#getCI_1.rs.body.$.title}"),
				arguments("the path with 1 hash code", "{#getCI_1.rs.body.$.Aa}", "{#getCI_1.rs.body.$.BB}"),
				arguments("the round", "{#getCI_1[*].rs.status}", "{#getCI_1[0].rs.status}"),
				arguments("the number and the element of a round", "{#loop_1.index}", "{#loop_1.item.$}"),
				arguments("the global variable with 1 hash code", "{#global.Aa}", "{#global.BB}"));
	}

	@Test
	void toStringHasNoPartOfTheReferenceWhenItsPathHoldsACredential() {
		assertFalse(key("{#getCI_1.rs.body.$[?(@.token == 'credential-1')].id}").toString().contains("credential"));
	}

	private static DataKey key(String text) {
		WorkflowReference reference = assertInstanceOf(Found.class,
				WorkflowReference.readText(text).iterator().next()).reference();
		return DataKey.of(reference);
	}

}
