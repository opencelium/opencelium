package io.opencelium.execution.reference;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.common.workflow.OrderEntry.If;
import io.opencelium.common.workflow.OrderEntry.Loop;
import io.opencelium.common.workflow.OrderEntry.Parallel;
import io.opencelium.common.workflow.OrderEntry.Script;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.reference.WorkflowReference.Found;
import io.opencelium.execution.reference.WorkflowReference.Incorrect;
import io.opencelium.execution.reference.WorkflowReference.Part;
import io.opencelium.execution.reference.WorkflowReference.Text;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/**
 * The reference <code>{#createCI_1.failed}</code> asks if the request of a node failed:
 * <ul>
 * <li>It has no path. The alias can have round selectors, and {@code ?} at the end permits a missing value.</li>
 * <li>Only a node that sends a request has {@code failed}: no script, no IF, no LOOP and no Parallel.</li>
 * <li>The rules for the reader are the ones of the response: the reader is later in the order, and not in another branch.
 * The reference has 1 round selector for each LOOP around the node that is not around the reader.</li>
 * <li>After the round selectors, a node that sends a list in more than 1 request can have a request selector.</li>
 * </ul>
 * The tests of the reader use this order:
 * <pre>
 * getTickets_1
 * loop_1
 *   createCI_1
 *   if_1        then: updateCI_1    else: deleteCI_1
 *   parallel_1  branch 0: notify_1  branch 1: mail_1
 *   script_1
 * sendReport_1
 * </pre>
 */
class FailedReferenceTest {

	private static final List<OrderEntry> ORDER = List.of(new Step("getTickets_1"),
			new Loop("loop_1",
					List.of(new Step("createCI_1"),
							new If("if_1", List.of(new Step("updateCI_1")), List.of(new Step("deleteCI_1"))),
							new Parallel("parallel_1", List.of(List.of(new Step("notify_1")), List.of(new Step("mail_1")))),
							new Script("script_1"))),
			new Step("sendReport_1"));

	private static final Set<String> ALIASES = Set.of("getTickets_1", "loop_1", "createCI_1", "if_1", "updateCI_1",
			"deleteCI_1", "parallel_1", "notify_1", "mail_1", "script_1", "sendReport_1");

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			{#createCI_1.failed}                       | false
			{#createCI_1.failed?}                      | true
			{#createCI_1[*].failed}                    | false
			{#createCI_1[0].failed}                    | false
			{#createCI_1[-1].failed?}                  | true
			{#createCI_1[*][{#loop_2.index}].failed}   | false
			""")
	void readTextGivesOneReferenceWhenTheTextAsksIfANodeFailed(String text, boolean optional) {
		WorkflowReference reference = referenceOf(text);

		assertAll(() -> assertEquals(optional, reference.optional(), "the missing value is permitted"),
				() -> assertEquals(0, reference.filterConditions(), "the conditions of a filter"));
	}

	@Test
	void readTextGivesTheTextAroundTheReferenceWhenATextHoldsIt() {
		List<Part> parts = partsOf("Failed: {#createCI_1.failed}.");

		assertEquals(3, parts.size(), "the parts");
		assertAll(() -> assertEquals(new Text("Failed: "), parts.getFirst()),
				() -> assertInstanceOf(Found.class, parts.get(1)),
				() -> assertEquals(new Text("."), parts.getLast()));
	}

	/** A correct reference comes first, so the wrong form is the only reason of the incorrect one. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#createCI_1.failed.$}", "{#createCI_1.failed.$.id}", "{#createCI_1.failed$}",
			"{#createCI_1.failed.}", "{#createCI_1.failed[0]}", "{#createCI_1.failed.failed}", "{#createCI_1.failed??}",
			"{#createCI_1.failed }", "{#createCI_1.Failed}", "{#createCI_1.fail}", "{#createCI_1.rs.failed}",
			"{#createCI_1.rq.failed}", "{#createCI_1[].failed}", "{#createCI_1[a].failed}", "{#.failed}",
			"{#webhook.failed}" })
	void readTextGivesIncorrectOnlyForTheSecondReferenceWhenItHasAWrongForm(String wrongForm) {
		List<Part> parts = partsOf("{#createCI_1.failed}" + wrongForm);

		assertEquals(2, parts.size(), "the parts");
		assertAll(() -> assertInstanceOf(Found.class, parts.getFirst()),
				() -> assertEquals(new Incorrect(), parts.getLast()));
	}

	@Test
	void referenceShowsNoPartOfTheTextWhenItsTextFormIsWritten() {
		String marker = "ocMarker" + UUID.randomUUID().toString().replace("-", "");

		WorkflowReference reference = referenceOf("{#" + marker + "[{#" + marker + ".index}].failed}");

		assertFalse(reference.toString().contains(marker), "the text form holds a part of the text");
	}

	@ParameterizedTest(name = "{1}, from {0}")
	@CsvSource(delimiter = '|', textBlock = """
			sendReport_1 | {#getTickets_1.failed}
			if_1         | {#createCI_1.failed}
			updateCI_1   | {#createCI_1.failed}
			script_1     | {#updateCI_1.failed}
			script_1     | {#mail_1.failed}
			sendReport_1 | {#createCI_1[*].failed}
			sendReport_1 | {#notify_1[-1].failed?}
			""")
	void examineGivesNoErrorWhenTheReaderIsAfterTheNode(String reader, String text) {
		assertEquals(Set.of(), examine(reader, text));
	}

	@ParameterizedTest(name = "{1}, from {0}")
	@CsvSource(delimiter = '|', textBlock = """
			a script      | sendReport_1 | {#script_1[*].failed}   | NO_REQUEST
			an IF         | script_1     | {#if_1.failed}          | NO_REQUEST
			a LOOP        | sendReport_1 | {#loop_1.failed}        | NO_REQUEST
			a Parallel    | script_1     | {#parallel_1.failed}    | NO_REQUEST
			no node       | script_1     | {#createCI_9.failed}    | UNKNOWN_NODE
			the reader    | createCI_1   | {#createCI_1.failed}    | NOT_BEFORE
			a later node  | getTickets_1 | {#sendReport_1.failed}  | NOT_BEFORE
			else          | updateCI_1   | {#deleteCI_1.failed}    | NOT_BEFORE
			a branch      | mail_1       | {#notify_1.failed}      | NOT_BEFORE
			no selector   | sendReport_1 | {#createCI_1.failed}    | ROUND_SELECTOR_COUNT
			the same LOOP | script_1     | {#createCI_1[*].failed} | ROUND_SELECTOR_COUNT
			2 selectors   | sendReport_1 | {#createCI_1[*][*].failed} | ROUND_SELECTOR_COUNT
			""")
	void examineGivesTheErrorWhenTheReaderCannotReadFailedOfTheNode(String form, String reader, String text,
			ReaderError error) {
		assertEquals(Set.of(error), examine(reader, text));
	}

	@ParameterizedTest(name = "{1}, from {0}")
	@CsvSource(delimiter = '|', textBlock = """
			sendReport_1 | {#getTickets_1[*].failed}
			sendReport_1 | {#getTickets_1[-1].failed?}
			sendReport_1 | {#createCI_1[*][*].failed}
			sendReport_1 | {#createCI_1[0][-1].failed}
			if_1         | {#createCI_1[*].failed}
			script_1     | {#createCI_1[1].failed}
			""")
	void examineGivesNoErrorOnlyForADividedNodeWhenTheReferenceHasARequestSelector(String reader, String text) {
		ReaderRule divided = ReaderRule.of(ALIASES, ORDER, Set.of("getTickets_1", "createCI_1"));

		assertEquals(Set.of(), divided.examine(reader, referenceOf(text)));
		assertEquals(Set.of(ReaderError.ROUND_SELECTOR_COUNT), examine(reader, text));
	}

	/** The number of the round is the one of {@code loop_1}, and the reader is after this LOOP. */
	@Test
	void examineGivesOutsideLoopWhenTheReaderIsNotInTheLoopOfTheIndexInTheRoundSelector() {
		assertEquals(Set.of(ReaderError.OUTSIDE_LOOP), examine("sendReport_1", "{#createCI_1[{#loop_1.index}].failed}"));
	}

	private static Set<ReaderError> examine(String reader, String text) {
		return ReaderRule.of(ALIASES, ORDER, Set.of()).examine(reader, referenceOf(text));
	}

	/** @return the reference that is the full text; each other text fails the test */
	private static WorkflowReference referenceOf(String text) {
		List<Part> parts = partsOf(text);
		assertEquals(1, parts.size(), "the parts of the text");
		return assertInstanceOf(Found.class, parts.getFirst()).reference();
	}

	/** Each part of the text, in the order of the iterator. */
	private static List<Part> partsOf(String text) {
		List<Part> parts = new ArrayList<>();
		WorkflowReference.readText(text).forEach(parts::add);
		return parts;
	}

}
