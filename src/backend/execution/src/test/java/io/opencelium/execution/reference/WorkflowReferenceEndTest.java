package io.opencelium.execution.reference;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The end of the reference that starts at an index of a text is the index after the brace that closes its opening
 * brace, also for a reference with a wrong form. A brace in a quoted text of the path does not count, and an index in a
 * bracket has its own 2 braces. A quote in a name in dot notation starts no quoted text. A text without that closing
 * brace gives -1.
 */
class WorkflowReferenceEndTest {

	@ParameterizedTest(name = "{0} from {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			{#global.id}                                 | 0  | 12
			5 == {#global.id} && {url}                   | 5  | 17
			{#global.id}{#loop_1.index}}                 | 12 | 27
			{#webhook.body.$['a}b']} == 'c}'             | 0  | 24
			{#webhook.body.$["a}b"]} == 'c}'             | 0  | 24
			{#webhook.body.$['a{b']} == 'c}'             | 0  | 24
			{#webhook.body.$['it\\'s}']} == 'c}'         | 0  | 27
			{#webhook.body.$.it's} == 'c}'               | 0  | 22
			{#webhook.body.$.ids[{#loop_1.index}].id} == 1 | 0 | 41
			{#webhook.body.$.ids[{#loop_1.index}].id} == 1 | 21 | 36
			{#x} == 5                                    | 0  | 4
			""")
	void endOfGivesTheIndexAfterTheClosingBraceWhenAReferenceStartsAtTheIndex(String text, int start, int end) {
		assertEquals(end, WorkflowReference.endOf(text, start));
	}

	/** In the last 3 rows, each closing brace after the start is in a quoted text or closes the brace of an index. */
	@ParameterizedTest(name = "{0} from {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			{#                                           | 0
			{#global.id == 5                             | 0
			{#global.id} == {#global.limit               | 16
			{#webhook.body.$['a} == 5                    | 0
			{#webhook.body.$['a}b'] == 5                 | 0
			{#webhook.body.$.ids[{#loop_1.index}].id     | 0
			""")
	void endOfGivesMinus1WhenTheTextHasNoClosingBraceForTheReference(String text, int start) {
		assertEquals(-1, WorkflowReference.endOf(text, start));
	}

}
