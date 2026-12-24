package io.opencelium.core.workflow.edit;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.core.workflow.shared.WorkflowBody;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The JSON Patch (RFC 6902) of a workflow with the operations {@code add}, {@code remove}, {@code replace},
 * {@code move} and {@code test}. It has 3 results:
 * <ul>
 * <li>The patched workflow, when each operation is successful. Each operation uses the result of the one before
 * it.</li>
 * <li>An invalid patch, which is incorrect for each workflow: more than 1,000 operations, another operation, a missing
 * field, a {@code move} of a value into itself, or an incorrect {@code path} or {@code from}. These 2 are incorrect when
 * they are no JSON Pointer, when they are not on {@code /name}, {@code /description}, {@code /settings} and
 * {@code /draft}, and when a step has more than 50,000 bytes in UTF-8 without its escape sequences. The JSON reader of
 * a workflow refuses a longer key, so a {@code PUT} could not send the patched workflow again.</li>
 * <li>A failed operation, which does not agree with the workflow, for example a part that the workflow does not have,
 * or a {@code test} with another value.</li>
 * </ul>
 * The last 2 name the index of the operation, from 0. The examination of the full patch comes first: the number of the
 * operations, then the form of each operation, and only then the operations on the workflow. The workflow before the
 * patch does not change.
 * <p>
 * The JSON texts of this test have an apostrophe in place of each quote. The strict JSON reader of a workflow reads
 * them, so each value has the Java type that the patch of a request gives.
 */
class JsonPatchTest {

	/** A correct operation, which agrees with each draft that has the number 1 at the key {@code a}. */
	private static final String TEST_OF_A = "{ 'op': 'test', 'path': '/draft/a', 'value': 1 }";

	/** The document of each example is the draft, because a patch can only change a part of a workflow. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("examplesOfRfc6902")
	void applyGivesTheDocumentOfTheExampleWhenThePatchIsASuccessfulExampleOfRfc6902(String example, String draft,
			String patch, String expected) {
		assertThat(draftAfter(draft, patch)).isEqualTo(json(expected));
	}

	static Stream<Arguments> examplesOfRfc6902() {
		return Stream.of(
				arguments("A.1 adding an object member", "{ 'foo': 'bar' }",
						"[ { 'op': 'add', 'path': '/draft/baz', 'value': 'qux' } ]", "{ 'baz': 'qux', 'foo': 'bar' }"),
				arguments("A.2 adding an array element", "{ 'foo': [ 'bar', 'baz' ] }",
						"[ { 'op': 'add', 'path': '/draft/foo/1', 'value': 'qux' } ]",
						"{ 'foo': [ 'bar', 'qux', 'baz' ] }"),
				arguments("A.3 removing an object member", "{ 'baz': 'qux', 'foo': 'bar' }",
						"[ { 'op': 'remove', 'path': '/draft/baz' } ]", "{ 'foo': 'bar' }"),
				arguments("A.4 removing an array element", "{ 'foo': [ 'bar', 'qux', 'baz' ] }",
						"[ { 'op': 'remove', 'path': '/draft/foo/1' } ]", "{ 'foo': [ 'bar', 'baz' ] }"),
				arguments("A.5 replacing a value", "{ 'baz': 'qux', 'foo': 'bar' }",
						"[ { 'op': 'replace', 'path': '/draft/baz', 'value': 'boo' } ]",
						"{ 'baz': 'boo', 'foo': 'bar' }"),
				arguments("A.6 moving a value",
						"{ 'foo': { 'bar': 'baz', 'waldo': 'fred' }, 'qux': { 'corge': 'grault' } }",
						"[ { 'op': 'move', 'from': '/draft/foo/waldo', 'path': '/draft/qux/thud' } ]",
						"{ 'foo': { 'bar': 'baz' }, 'qux': { 'corge': 'grault', 'thud': 'fred' } }"),
				arguments("A.7 moving an array element", "{ 'foo': [ 'all', 'grass', 'cows', 'eat' ] }",
						"[ { 'op': 'move', 'from': '/draft/foo/1', 'path': '/draft/foo/3' } ]",
						"{ 'foo': [ 'all', 'cows', 'eat', 'grass' ] }"),
				arguments("A.8 testing a value: success", "{ 'baz': 'qux', 'foo': [ 'a', 2, 'c' ] }",
						"[ { 'op': 'test', 'path': '/draft/baz', 'value': 'qux' },"
								+ " { 'op': 'test', 'path': '/draft/foo/1', 'value': 2 } ]",
						"{ 'baz': 'qux', 'foo': [ 'a', 2, 'c' ] }"),
				arguments("A.10 adding a nested member object", "{ 'foo': 'bar' }",
						"[ { 'op': 'add', 'path': '/draft/child', 'value': { 'grandchild': {} } } ]",
						"{ 'foo': 'bar', 'child': { 'grandchild': {} } }"),
				arguments("A.11 ignoring unrecognized elements", "{ 'foo': 'bar' }",
						"[ { 'op': 'add', 'path': '/draft/baz', 'value': 'qux', 'xyz': 123 } ]",
						"{ 'foo': 'bar', 'baz': 'qux' }"),
				arguments("A.14 ~ escape ordering", "{ '/': 9, '~1': 10 }",
						"[ { 'op': 'test', 'path': '/draft/~01', 'value': 10 } ]", "{ '/': 9, '~1': 10 }"),
				arguments("A.16 adding an array value", "{ 'foo': [ 'bar' ] }",
						"[ { 'op': 'add', 'path': '/draft/foo/-', 'value': [ 'abc', 'def' ] } ]",
						"{ 'foo': [ 'bar', [ 'abc', 'def' ] ] }"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("failingExamplesOfRfc6902")
	void applyGivesTheFailedOperationWhenThePatchIsAFailingExampleOfRfc6902(String example, String draft,
			String patch) {
		assertThat(apply(draft, patch)).isEqualTo(new PatchResult.Failed(0));
	}

	static Stream<Arguments> failingExamplesOfRfc6902() {
		return Stream.of(
				arguments("A.9 testing a value: error", "{ 'baz': 'qux' }",
						"[ { 'op': 'test', 'path': '/draft/baz', 'value': 'bar' } ]"),
				arguments("A.12 adding to a nonexistent target", "{ 'foo': 'bar' }",
						"[ { 'op': 'add', 'path': '/draft/baz/bat', 'value': 'qux' } ]"),
				arguments("A.15 comparing strings and numbers", "{ '/': 9, '~1': 10 }",
						"[ { 'op': 'test', 'path': '/draft/~01', 'value': '10' } ]"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("successfulPatches")
	void applyGivesThePatchedDraftWhenEachOperationAgreesWithTheWorkflow(String form, String draft, String patch,
			String expected) {
		assertThat(draftAfter(draft, patch)).isEqualTo(json(expected));
	}

	/** The key {@code -} and a key of digits have a special meaning only in a list. */
	static Stream<Arguments> successfulPatches() {
		return Stream.of(arguments("no operation", "{ 'a': 1 }", "[]", "{ 'a': 1 }"),
				arguments("an add at a key that the object has", "{ 'a': 1, 'b': 2 }",
						"[ { 'op': 'add', 'path': '/draft/a', 'value': [ 3 ] } ]", "{ 'a': [ 3 ], 'b': 2 }"),
				arguments("an add at the index 0", "{ 'a': [ 1 ] }",
						"[ { 'op': 'add', 'path': '/draft/a/0', 'value': 2 } ]", "{ 'a': [ 2, 1 ] }"),
				arguments("an add at the index after the last element", "{ 'a': [ 1 ] }",
						"[ { 'op': 'add', 'path': '/draft/a/1', 'value': 2 } ]", "{ 'a': [ 1, 2 ] }"),
				arguments("an add to an empty list", "{ 'a': [] }",
						"[ { 'op': 'add', 'path': '/draft/a/0', 'value': 1 } ]", "{ 'a': [ 1 ] }"),
				arguments("an add of null", "{ 'a': [ 1 ] }",
						"[ { 'op': 'add', 'path': '/draft/b', 'value': null },"
								+ " { 'op': 'add', 'path': '/draft/a/0', 'value': null } ]",
						"{ 'a': [ null, 1 ], 'b': null }"),
				arguments("the keys -, 0, 01 and no character in an object", "{ 'a': {} }",
						"[ { 'op': 'add', 'path': '/draft/a/-', 'value': 1 },"
								+ " { 'op': 'add', 'path': '/draft/a/0', 'value': 2 },"
								+ " { 'op': 'add', 'path': '/draft/a/01', 'value': 3 },"
								+ " { 'op': 'add', 'path': '/draft/a/', 'value': 4 } ]",
						"{ 'a': { '-': 1, '0': 2, '01': 3, '': 4 } }"),
				arguments("a replace of a list element", "{ 'a': [ 1, 2, 3 ] }",
						"[ { 'op': 'replace', 'path': '/draft/a/1', 'value': 4 } ]", "{ 'a': [ 1, 4, 3 ] }"),
				arguments("a replace and a remove of null", "{ 'a': null, 'b': null }",
						"[ { 'op': 'replace', 'path': '/draft/a', 'value': 1 }, { 'op': 'remove', 'path': '/draft/b' } ]",
						"{ 'a': 1 }"),
				arguments("a move to a key that the object has", "{ 'a': 1, 'b': 2 }",
						"[ { 'op': 'move', 'from': '/draft/a', 'path': '/draft/b' } ]", "{ 'b': 1 }"),
				arguments("a move to its own place", "{ 'a': [ 1, 2 ] }",
						"[ { 'op': 'move', 'from': '/draft/a/0', 'path': '/draft/a/0' } ]", "{ 'a': [ 1, 2 ] }"),
				arguments("a move to a key that starts with the old key", "{ 'a': { 'b': 1 } }",
						"[ { 'op': 'move', 'from': '/draft/a', 'path': '/draft/ab' } ]", "{ 'ab': { 'b': 1 } }"),
				arguments("a move to its parent", "{ 'a': { 'b': { 'c': 1 } } }",
						"[ { 'op': 'move', 'from': '/draft/a/b', 'path': '/draft/a' } ]", "{ 'a': { 'c': 1 } }"),
				arguments("a move to the end of its list", "{ 'a': [ 1, 2, 3 ] }",
						"[ { 'op': 'move', 'from': '/draft/a/0', 'path': '/draft/a/-' } ]", "{ 'a': [ 2, 3, 1 ] }"),
				arguments("fields that the operation does not have", "{ 'a': 1, 'b': 2 }",
						"[ { 'op': 'add', 'path': '/draft/c', 'from': '/owner', 'value': 3 },"
								+ " { 'op': 'remove', 'path': '/draft/b', 'value': 5 } ]",
						"{ 'a': 1, 'c': 3 }"),
				arguments("operations that use the result of the operation before them", "{ 'a': 1 }",
						"[ { 'op': 'add', 'path': '/draft/b', 'value': [] },"
								+ " { 'op': 'add', 'path': '/draft/b/-', 'value': { 'c': 1 } },"
								+ " { 'op': 'add', 'path': '/draft/b/-', 'value': 2 },"
								+ " { 'op': 'move', 'from': '/draft/b/0/c', 'path': '/draft/a' },"
								+ " { 'op': 'remove', 'path': '/draft/b/0' },"
								+ " { 'op': 'test', 'path': '/draft/b/0', 'value': 2 } ]",
						"{ 'a': 1, 'b': [ 2 ] }"));
	}

	/** The read form of a workflow without a description has the field {@code description} with {@code null}. */
	@Test
	void applyChangesTheNameTheDescriptionAndTheDraftWhenThePathsNameThem() {
		PatchResult result = JsonPatch.apply(patch("""
				[ { 'op': 'test', 'path': '/description', 'value': null },
				  { 'op': 'replace', 'path': '/description', 'value': 'Each hour.' },
				  { 'op': 'replace', 'path': '/name', 'value': 'Sync orders' },
				  { 'op': 'replace', 'path': '/draft', 'value': { 'order': [] } } ]
				"""), workflow("{ 'name': 'Sync tickets', 'description': null, 'draft': { 'nodes': {} } }"));

		assertThat(fieldsOf(result))
			.isEqualTo(json("{ 'name': 'Sync orders', 'description': 'Each hour.', 'draft': { 'order': [] } }"));
	}

	/** The rules of a workflow name a missing field after the patch, so the patch itself has no error. */
	@Test
	void applyGivesAWorkflowWithoutTheFieldsWhenThePatchRemovesTheNameTheDescriptionAndTheDraft() {
		PatchResult result = JsonPatch.apply(patch("""
				[ { 'op': 'remove', 'path': '/name' }, { 'op': 'remove', 'path': '/description' },
				  { 'op': 'remove', 'path': '/draft' } ]
				"""), workflow("{ 'name': 'Sync tickets', 'description': 'Each hour.', 'draft': { 'nodes': {} } }"));

		assertThat(fieldsOf(result)).isEmpty();
	}

	/** The read form of a workflow without a choice has the field {@code settings} with an empty object. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("patchesOfTheSettings")
	void applyChangesOnlyThePartOfThePathWhenThePathIsOnTheSettings(String form, String settings, String patch,
			String expected) {
		PatchResult result = JsonPatch.apply(patch(patch),
				workflow("{ 'name': 'Sync tickets', 'settings': " + settings + ", 'draft': { 'a': 1 } }"));

		assertThat(fieldsOf(result))
			.isEqualTo(json("{ 'name': 'Sync tickets', 'settings': " + expected + ", 'draft': { 'a': 1 } }"));
	}

	static Stream<Arguments> patchesOfTheSettings() {
		return Stream.of(
				arguments("a replace of a choice", "{ 'timeZone': 'Europe/Berlin', 'secondStart': 'skip' }",
						"[ { 'op': 'replace', 'path': '/settings/timeZone', 'value': 'Asia/Tashkent' } ]",
						"{ 'timeZone': 'Asia/Tashkent', 'secondStart': 'skip' }"),
				arguments("an add of the first choice", "{}",
						"[ { 'op': 'add', 'path': '/settings/timeZone', 'value': 'Asia/Tashkent' } ]",
						"{ 'timeZone': 'Asia/Tashkent' }"),
				arguments("a remove of a choice", "{ 'timeZone': 'Europe/Berlin', 'secondStart': 'skip' }",
						"[ { 'op': 'remove', 'path': '/settings/secondStart' } ]", "{ 'timeZone': 'Europe/Berlin' }"),
				arguments("a test and a replace in the full log", "{ 'fullLog': { 'enabled': false, 'keepFailed': 3 } }",
						"[ { 'op': 'test', 'path': '/settings/fullLog/enabled', 'value': false },"
								+ " { 'op': 'replace', 'path': '/settings/fullLog/enabled', 'value': true } ]",
						"{ 'fullLog': { 'enabled': true, 'keepFailed': 3 } }"),
				arguments("a move in the settings", "{ 'fullLog': { 'enabled': true, 'keepFailed': 3 } }",
						"[ { 'op': 'move', 'from': '/settings/fullLog/keepFailed',"
								+ " 'path': '/settings/fullLog/keepSuccessful' } ]",
						"{ 'fullLog': { 'enabled': true, 'keepSuccessful': 3 } }"),
				arguments("a replace of all settings", "{ 'timeZone': 'Europe/Berlin', 'secondStart': 'skip' }",
						"[ { 'op': 'replace', 'path': '/settings', 'value': { 'maxDurationSeconds': 600 } } ]",
						"{ 'maxDurationSeconds': 600 }"));
	}

	/** A workflow without a choice for the full log has no object for the add. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("failedOperationsOnTheSettings")
	void applyGivesTheFailedOperationWhenTheOperationDoesNotAgreeWithTheSettings(String form, String operation) {
		PatchResult result = JsonPatch.apply(patch("[ " + operation + " ]"), workflow(
				"{ 'name': 'Sync tickets', 'settings': { 'timeZone': 'Europe/Berlin' }, 'draft': { 'a': 1 } }"));

		assertThat(result).isEqualTo(new PatchResult.Failed(0));
	}

	static Stream<Arguments> failedOperationsOnTheSettings() {
		return Stream.of(
				arguments("an add below a full log that is not there",
						"{ 'op': 'add', 'path': '/settings/fullLog/enabled', 'value': true }"),
				arguments("a replace of an unknown choice",
						"{ 'op': 'replace', 'path': '/settings/secondStart', 'value': 'wait' }"),
				arguments("a remove of an unknown choice", "{ 'op': 'remove', 'path': '/settings/secondStart' }"),
				arguments("a test with another value",
						"{ 'op': 'test', 'path': '/settings/timeZone', 'value': 'Asia/Tashkent' }"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("failedOperations")
	void applyGivesTheIndexOfTheOperationWhenItDoesNotAgreeWithTheWorkflow(String form, String operation) {
		String draft = "{ 'list': [ 'a', 'b' ], 'object': { 'c': null }, 'text': 'd', 'none': null }";

		PatchResult result = apply(draft, "[ { 'op': 'add', 'path': '/draft/new', 'value': 1 }, " + operation
				+ ", { 'op': 'remove', 'path': '/draft/new' } ]");

		assertThat(result).isEqualTo(new PatchResult.Failed(1));
	}

	/**
	 * RFC 6901 permits only the digits 0 to 9 in an index, without a 0 at its start. The character {@code -} is the
	 * place after the last element, which only an {@code add} and the {@code path} of a {@code move} can use.
	 */
	static Stream<Arguments> failedOperations() {
		return Stream.of(
				arguments("a remove of an unknown key", "{ 'op': 'remove', 'path': '/draft/object/x' }"),
				arguments("a remove after the last element", "{ 'op': 'remove', 'path': '/draft/list/2' }"),
				arguments("a remove at -", "{ 'op': 'remove', 'path': '/draft/list/-' }"),
				arguments("a replace of an unknown key", "{ 'op': 'replace', 'path': '/draft/x', 'value': 1 }"),
				arguments("a replace after the last element",
						"{ 'op': 'replace', 'path': '/draft/list/2', 'value': 1 }"),
				arguments("a replace at -", "{ 'op': 'replace', 'path': '/draft/list/-', 'value': 1 }"),
				arguments("a test of an unknown key with null", "{ 'op': 'test', 'path': '/draft/x', 'value': null }"),
				arguments("a test at -", "{ 'op': 'test', 'path': '/draft/list/-', 'value': 'b' }"),
				arguments("an add 1 place after the end", "{ 'op': 'add', 'path': '/draft/list/3', 'value': 1 }"),
				arguments("an add below -", "{ 'op': 'add', 'path': '/draft/list/-/x', 'value': 1 }"),
				arguments("an add below a text", "{ 'op': 'add', 'path': '/draft/text/0', 'value': 1 }"),
				arguments("an add below null", "{ 'op': 'add', 'path': '/draft/none/x', 'value': 1 }"),
				arguments("an add below an unknown key", "{ 'op': 'add', 'path': '/draft/x/y', 'value': 1 }"),
				arguments("a move from an unknown key",
						"{ 'op': 'move', 'from': '/draft/x', 'path': '/draft/object/y' }"),
				arguments("a move from -", "{ 'op': 'move', 'from': '/draft/list/-', 'path': '/draft/object/y' }"),
				arguments("a move below an unknown key",
						"{ 'op': 'move', 'from': '/draft/text', 'path': '/draft/x/y' }"),
				arguments("a move after the end of the list without the element",
						"{ 'op': 'move', 'from': '/draft/list/0', 'path': '/draft/list/2' }"),
				arguments("the index 01", "{ 'op': 'test', 'path': '/draft/list/01', 'value': 'b' }"),
				arguments("the index 00", "{ 'op': 'test', 'path': '/draft/list/00', 'value': 'a' }"),
				arguments("the index -1", "{ 'op': 'test', 'path': '/draft/list/-1', 'value': 'b' }"),
				arguments("the index +1", "{ 'op': 'test', 'path': '/draft/list/+1', 'value': 'b' }"),
				arguments("the index 1.0", "{ 'op': 'test', 'path': '/draft/list/1.0', 'value': 'b' }"),
				arguments("the digit 1 of the Arabic script",
						"{ 'op': 'test', 'path': '/draft/list/\u0661', 'value': 'b' }"),
				arguments("a key in a list", "{ 'op': 'test', 'path': '/draft/list/length', 'value': 2 }"),
				arguments("an empty step in a list", "{ 'op': 'test', 'path': '/draft/list/', 'value': 'a' }"),
				arguments("the index 2 to the power of 32, which is 0 in 32 bits",
						"{ 'op': 'test', 'path': '/draft/list/4294967296', 'value': 'a' }"),
				arguments("the index 2 to the power of 64, which is 0 in 64 bits",
						"{ 'op': 'test', 'path': '/draft/list/18446744073709551616', 'value': 'a' }"),
				arguments("a path of 1,000,000 steps",
						"{ 'op': 'remove', 'path': '/draft" + "/a".repeat(1_000_000) + "' }"));
	}

	/** The name is a text, and the description is a text or null, so they have no part that a path can name. */
	@ParameterizedTest(name = "{0} with the description {1}")
	@CsvSource(quoteCharacter = '"', textBlock = """
			/name/x,        'Each hour.'
			/name/0,        'Each hour.'
			/description/x, 'Each hour.'
			/description/x, null
			""")
	void applyGivesTheFailedOperationWhenThePathIsBelowTheNameOrTheDescription(String path, String description) {
		PatchResult result = JsonPatch.apply(
				patch("[ { 'op': 'remove', 'path': '/draft/a' }, { 'op': 'add', 'path': '" + path + "', 'value': 1 } ]"),
				workflow("{ 'name': 'Sync tickets', 'description': " + description + ", 'draft': { 'a': 1 } }"));

		assertThat(result).isEqualTo(new PatchResult.Failed(1));
	}

	/**
	 * After the remove of the element 0, the next element has the index 0, but a value cannot go into itself. The
	 * workflow does not have the element 9, so the form of the operation decides and not the workflow.
	 */
	@ParameterizedTest(name = "{0} to {1}")
	@CsvSource({ "/draft/list/0, /draft/list/0/c", "/draft/list/0, /draft/list/0/a/b", "/draft/list/9, /draft/list/9/c",
			"/draft, /draft/list/0" })
	void applyGivesTheIndexOfTheIncorrectOperationWhenAMovePutsAValueIntoItself(String from, String path) {
		PatchResult result = apply("{ 'a': 1, 'list': [ { 'a': {} }, { 'a': {} } ] }",
				"[ { 'op': 'remove', 'path': '/draft/a' }, { 'op': 'move', 'from': '" + from + "', 'path': '" + path
						+ "' } ]");

		assertThat(result).isEqualTo(new PatchResult.Invalid(1));
	}

	@ParameterizedTest(name = "{0} and {1}")
	@MethodSource("equalValues")
	void applyPassesATestWhenTheTwoValuesAreEqual(String stored, String tested) {
		String draft = "{ 'a': " + stored + " }";

		assertThat(draftAfter(draft, "[ { 'op': 'test', 'path': '/draft/a', 'value': " + tested + " } ]"))
			.isEqualTo(json(draft));
	}

	/** RFC 6902 compares 2 numbers by their value, and 2 objects without the order of their keys. */
	static Stream<Arguments> equalValues() {
		return Stream.of(arguments("1", "1.0"), arguments("1.50", "1.5"), arguments("100", "1E+2"),
				arguments("0", "-0.0"), arguments("12345678901234567890", "12345678901234567890.0"),
				arguments("null", "null"), arguments("true", "true"), arguments("{}", "{}"), arguments("[]", "[]"),
				arguments("{ 'b': 1, 'c': [ 2, null ] }", "{ 'c': [ 2.0, null ], 'b': 1.0 }"));
	}

	@ParameterizedTest(name = "{0} and {1}")
	@MethodSource("differentValues")
	void applyFailsATestWhenTheTwoValuesAreDifferent(String stored, String tested) {
		assertThat(apply("{ 'a': " + stored + " }",
				"[ { 'op': 'test', 'path': '/draft/a', 'value': " + tested + " } ]"))
			.isEqualTo(new PatchResult.Failed(0));
	}

	/** The first 2 pairs are equal in the binary form with 64 bits, and 1E+999999999 without an exponent has 1 GB. */
	static Stream<Arguments> differentValues() {
		return Stream.of(arguments("9007199254740993", "9007199254740992"),
				arguments("9007199254740993", "9007199254740992.0"), arguments("1", "1E+999999999"),
				arguments("1E+999999999", "1E+999999998"), arguments("true", "'true'"), arguments("0", "false"),
				arguments("null", "'null'"), arguments("0", "null"), arguments("'A'", "'a'"), arguments("[]", "{}"),
				arguments("[ 1, 2 ]", "[ 2, 1 ]"), arguments("[ 1 ]", "[ 1, 1 ]"),
				arguments("{ 'b': null }", "{ 'c': null }"), arguments("{ 'b': 1 }", "{ 'b': 1, 'c': null }"),
				arguments("{ 'b': [ { 'c': 1 } ] }", "{ 'b': [ { 'c': 2 } ] }"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectOperations")
	void applyGivesTheIndexOfTheOperationWhenItIsIncorrectForEachWorkflow(String form, String operation) {
		PatchResult result = apply("{ 'a': 1, 'b': 2 }",
				"[ { 'op': 'remove', 'path': '/draft/b' }, " + operation + " ]");

		assertThat(result).isEqualTo(new PatchResult.Invalid(1));
	}

	static Stream<Arguments> incorrectOperations() {
		return Stream.of(
				arguments("the operation copy", "{ 'op': 'copy', 'from': '/draft/a', 'path': '/draft/c' }"),
				arguments("an unknown operation", "{ 'op': 'merge', 'path': '/draft/a', 'value': 1 }"),
				arguments("an operation in capital letters", "{ 'op': 'ADD', 'path': '/draft/a', 'value': 1 }"),
				arguments("no op", "{ 'path': '/draft/a', 'value': 1 }"),
				arguments("an op that is no text", "{ 'op': [ 'add' ], 'path': '/draft/a', 'value': 1 }"),
				arguments("no path", "{ 'op': 'remove' }"),
				arguments("a path that is null", "{ 'op': 'remove', 'path': null }"),
				arguments("a path that is no text", "{ 'op': 'remove', 'path': [ 'draft', 'a' ] }"),
				arguments("a path without a slash at its start", "{ 'op': 'remove', 'path': 'draft/a' }"),
				arguments("a path with an unknown escape sequence", "{ 'op': 'remove', 'path': '/draft/a~2' }"),
				arguments("the path of the full workflow", "{ 'op': 'replace', 'path': '', 'value': {} }"),
				arguments("the path of the empty key", "{ 'op': 'add', 'path': '/', 'value': 1 }"),
				arguments("the path of the owner", "{ 'op': 'replace', 'path': '/owner', 'value': 'c' }"),
				arguments("the path of the key", "{ 'op': 'test', 'path': '/key', 'value': 'c' }"),
				arguments("the path of a warning", "{ 'op': 'remove', 'path': '/warnings/0' }"),
				arguments("a path that starts with the text /draft", "{ 'op': 'add', 'path': '/drafts', 'value': 1 }"),
				arguments("a path in capital letters", "{ 'op': 'add', 'path': '/Name', 'value': 'c' }"),
				arguments("an add without a value", "{ 'op': 'add', 'path': '/draft/c' }"),
				arguments("a replace without a value", "{ 'op': 'replace', 'path': '/draft/a' }"),
				arguments("a test without a value", "{ 'op': 'test', 'path': '/draft/a' }"),
				arguments("a move without from", "{ 'op': 'move', 'path': '/draft/c' }"),
				arguments("a from that is no text", "{ 'op': 'move', 'from': 0, 'path': '/draft/c' }"),
				arguments("a from without a slash at its start",
						"{ 'op': 'move', 'from': 'draft/a', 'path': '/draft/c' }"),
				arguments("the from of the owner", "{ 'op': 'move', 'from': '/owner', 'path': '/draft/c' }"),
				arguments("the from of the full workflow", "{ 'op': 'move', 'from': '', 'path': '/draft/c' }"),
				arguments("a text in place of an operation", "'remove'"),
				arguments("null in place of an operation", "null"),
				arguments("a list in place of an operation", "[ { 'op': 'remove', 'path': '/draft/a' } ]"));
	}

	/** The first operation fails, but the examination of the full patch comes before the first operation. */
	@Test
	void applyGivesTheIncorrectOperationWhenAnOperationBeforeItFails() {
		PatchResult result = apply("{ 'a': 1 }",
				"[ { 'op': 'test', 'path': '/draft/a', 'value': 2 },"
						+ " { 'op': 'copy', 'from': '/draft/a', 'path': '/draft/b' } ]");

		assertThat(result).isEqualTo(new PatchResult.Invalid(1));
	}

	/** The index 1,000 is the first one above the limit. Each operation is correct, or only the first one is not. */
	@ParameterizedTest(name = "the first operation is {0}")
	@ValueSource(strings = { "test", "copy" })
	void applyGivesTheFirstOperationAboveTheLimitWhenThePatchHas1001Operations(String first) {
		PatchResult result = apply("{ 'a': 1 }", "[ { 'op': '" + first + "', 'path': '/draft/a', 'value': 1 }, "
				+ String.join(", ", Collections.nCopies(1_000, TEST_OF_A)) + " ]");

		assertThat(result).isEqualTo(new PatchResult.Invalid(1_000));
	}

	@Test
	void applyGivesTheWorkflowWhenThePatchHas1000Operations() {
		assertThat(draftAfter("{ 'a': 1 }", "[ " + String.join(", ", Collections.nCopies(1_000, TEST_OF_A)) + " ]"))
			.isEqualTo(json("{ 'a': 1 }"));
	}

	/**
	 * 50,000 bytes in UTF-8 are the limit of the JSON reader for a key, so a {@code PUT} can send each of these keys
	 * again. The step of the last case has 60,000 bytes with its escape sequences, and its key has 30,000.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("stepsInTheLimit")
	void applyGivesTheWorkflowWhenAStepOfThePathHas50000BytesOrLess(String form, String step, String key) {
		assertThat(draftAfter("{}", "[ { 'op': 'add', 'path': '/draft/" + step + "', 'value': 1 } ]"))
			.isEqualTo(Map.of(key, 1));
	}

	static Stream<Arguments> stepsInTheLimit() {
		return Stream.of(arguments("50,000 characters of 1 byte", "k".repeat(50_000), "k".repeat(50_000)),
				arguments("25,000 characters of 2 bytes", "\u00fc".repeat(25_000), "\u00fc".repeat(25_000)),
				arguments("30,000 escape sequences", "~1".repeat(30_000), "/".repeat(30_000)));
	}

	/**
	 * Without the limit, the first 2 cases succeed, because an add makes the key. The other cases fail, because the
	 * workflow has no such key.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("operationsWithALongStep")
	void applyGivesTheIndexOfTheIncorrectOperationWhenAStepHasMoreThan50000Bytes(String form, String operation) {
		PatchResult result = apply("{ 'a': 1, 'b': 2 }", "[ { 'op': 'remove', 'path': '/draft/b' }, " + operation + " ]");

		assertThat(result).isEqualTo(new PatchResult.Invalid(1));
	}

	static Stream<Arguments> operationsWithALongStep() {
		String step = "k".repeat(50_001);
		return Stream.of(
				arguments("the last step of path", "{ 'op': 'add', 'path': '/draft/" + step + "', 'value': 1 }"),
				arguments("the last step of path with 25,001 characters of 2 bytes",
						"{ 'op': 'add', 'path': '/draft/" + "\u00fc".repeat(25_001) + "', 'value': 1 }"),
				arguments("a step in the middle of path", "{ 'op': 'remove', 'path': '/draft/" + step + "/a' }"),
				arguments("a step of from", "{ 'op': 'move', 'from': '/draft/" + step + "', 'path': '/draft/c' }"));
	}

	/** The second operation changes the value that the first one adds, so a patch that keeps no copy changes itself. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("patchesWithAnAddedList")
	void applyLeavesTheWorkflowAndThePatchAsTheyWereWhenThePatchSucceedsOrFails(String end, String test,
			PatchResult expected) {
		String fields = "{ 'name': 'Sync tickets', 'draft': { 'a': { 'b': [ 1, 2 ] } } }";
		String text = "[ { 'op': 'add', 'path': '/draft/a/c', 'value': [ 3 ] },"
				+ " { 'op': 'add', 'path': '/draft/a/c/-', 'value': 4 }, { 'op': 'remove', 'path': '/draft/a/b/0' }, "
				+ test + " ]";
		WorkflowBody workflow = workflow(fields);
		List<?> patch = patch(text);

		PatchResult first = JsonPatch.apply(patch, workflow);
		PatchResult second = JsonPatch.apply(patch, workflow);

		assertThat(first).as("the first result").isEqualTo(expected);
		assertThat(second).as("the second result").isEqualTo(expected);
		assertThat(workflow.fields()).as("the workflow before the patch").isEqualTo(json(fields));
		assertThat(patch).as("the patch").isEqualTo(json(text));
	}

	static Stream<Arguments> patchesWithAnAddedList() {
		return Stream.of(
				arguments("a successful test", "{ 'op': 'test', 'path': '/draft/a/b/0', 'value': 2 }",
						new PatchResult.Patched(
								workflow("{ 'name': 'Sync tickets', 'draft': { 'a': { 'b': [ 2 ], 'c': [ 3, 4 ] } } }"))),
				arguments("a failed test", "{ 'op': 'test', 'path': '/draft/a/b/0', 'value': 1 }",
						new PatchResult.Failed(3)));
	}

	private static Object draftAfter(String draft, String patch) {
		return fieldsOf(apply(draft, patch)).get("draft");
	}

	/** The fields of the patched workflow; the result must be one. */
	private static Map<String, Object> fieldsOf(PatchResult result) {
		assertThat(result).as("the result").isInstanceOf(PatchResult.Patched.class);
		return ((PatchResult.Patched) result).workflow().fields();
	}

	private static PatchResult apply(String draft, String patch) {
		return JsonPatch.apply(patch(patch), workflow("{ 'name': 'Sync tickets', 'draft': " + draft + " }"));
	}

	private static List<?> patch(String json) {
		return (List<?>) json(json);
	}

	private static Object json(String json) {
		return workflow("{ 'value': " + json + " }").fields().get("value");
	}

	private static WorkflowBody workflow(String json) {
		return WorkflowBody.parse(json.replace('\'', '"').getBytes(UTF_8)).orElseThrow();
	}

}
