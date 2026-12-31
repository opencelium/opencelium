package io.opencelium.execution.reference;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.common.workflow.OrderEntry.If;
import io.opencelium.common.workflow.OrderEntry.Loop;
import io.opencelium.common.workflow.OrderEntry.Script;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.testsupport.fixture.RunFixture;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// The source list is the list at the first `[*]`, filter or slice of a reference.
class ReferenceSourceListTest {

	private static final List<OrderEntry> ORDER = List.of(new Step("getTickets_1"), new Step("getUsers_1"),
			new Loop("loop_1", List.of(new Step("createCI_1"), new If("if_1", List.of(new Step("updateCI_1")), List.of()),
					new Loop("loop_2", List.of(new Step("createPort_1"), new Step("checkPort_1"))), new Script("script_1"),
					new Step("closeTicket_1"))),
			new Loop("loop_3", List.of(new Step("report_1"))), new Step("sendReport_1"));

	@ParameterizedTest(name = "{0}: {2} and {3}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			2 fields of an element              | sendReport_1  | {#getTickets_1.rs.body.$.result[*].id} | {#getTickets_1.rs.body.$.result[*].title}
			1 field permits a missing value     | sendReport_1  | {#getTickets_1.rs.body.$.result[*].id} | {#getTickets_1.rs.body.$.result[*].title?}
			the element and a field of it       | sendReport_1  | {#getTickets_1.rs.body.$.result[*]} | {#getTickets_1.rs.body.$.result[*].id}
			a second list                       | sendReport_1  | {#getTickets_1.rs.body.$.result[*].tags[*]} | {#getTickets_1.rs.body.$.result[*].id}
			a filter after the source list      | sendReport_1  | {#getTickets_1.rs.body.$.result[*].tags[?(@.main == true)].id} | {#getTickets_1.rs.body.$.result[*].id}
			a filter with $ after the list      | sendReport_1  | {#getTickets_1.rs.body.$.result[*].tags[?(@.id == $.main)].id} | {#getTickets_1.rs.body.$.result[*].id}
			a filter                            | sendReport_1  | {#getTickets_1.rs.body.$.result[?(@.state == 'open')].id} | {#getTickets_1.rs.body.$.result[?(@.state == 'open')].title}
			a filter with $                     | sendReport_1  | {#getTickets_1.rs.body.$.result[?(@.team == $.team)].id} | {#getTickets_1.rs.body.$.result[?(@.team == $.team)].title}
			a slice                             | sendReport_1  | {#getTickets_1.rs.body.$.result[0:2].id} | {#getTickets_1.rs.body.$.result[0:2].title}
			the full body                       | sendReport_1  | {#getTickets_1.rs.body.$[*].id} | {#getTickets_1.rs.body.$[*].title}
			2 nodes of 1 LOOP                   | sendReport_1  | {#createCI_1[*].rs.body.$.id} | {#closeTicket_1[*].rs.body.$.state}
			a node in an IF in the LOOP         | sendReport_1  | {#createCI_1[*].rs.body.$.id} | {#updateCI_1[*].rs.body.$.id}
			a script in the LOOP                | sendReport_1  | {#createCI_1[*].rs.body.$.id} | {#script_1[*].result.$.id}
			2 parts of a round                  | sendReport_1  | {#createCI_1[*].rs.status} | {#createCI_1[*].rq.body.$.title}
			failed of a round                   | sendReport_1  | {#createCI_1[*].failed} | {#createCI_1[*].rs.body.$.id}
			a list in a round                   | sendReport_1  | {#createCI_1[*].rs.body.$.ports[*].id} | {#createCI_1[*].rs.body.$.id}
			the rounds of a LOOP in the LOOP    | sendReport_1  | {#createPort_1[*][*].rs.body.$.id} | {#createCI_1[*].rs.body.$.id}
			the first round of the inner LOOP   | sendReport_1  | {#createPort_1[*][0].rs.body.$.id} | {#createCI_1[*].rs.body.$.id}
			the requests in each round          | sendReport_1  | {#createCI_1[*][*].rs.body.$.id} | {#closeTicket_1[*].rs.body.$.id}
			the inner LOOP in 1 round           | sendReport_1  | {#createPort_1[0][*].rs.body.$.id} | {#checkPort_1[0][*].rs.body.$.id}
			the inner LOOP, from the outer LOOP | closeTicket_1 | {#createPort_1[*].rs.body.$.id} | {#checkPort_1[*].rs.body.$.id}
			the requests of 1 node              | sendReport_1  | {#getTickets_1[*].rs.body.$.id} | {#getTickets_1[*].rs.status}
			a list in 1 round                   | sendReport_1  | {#createCI_1[0].rs.body.$.ports[*].id} | {#createCI_1[0].rs.body.$.ports[*].name}
			a list in the own round             | closeTicket_1 | {#createCI_1.rs.body.$.ports[*].id} | {#createCI_1.rs.body.$.ports[*].name}
			a list in the element of a LOOP     | closeTicket_1 | {#loop_1.item.$.tags[*].id} | {#loop_1.item.$.tags[*].name}
			a list at the number of a round     | report_1      | {#getTickets_1.rs.body.$.pages[{#loop_3.index}].rows[*].id} | {#getTickets_1.rs.body.$.pages[{#loop_3.index}].rows[*].title}
			the start data                      | sendReport_1  | {#webhook.body.$.tickets[*].id} | {#webhook.body.$.tickets[*].title}
			a global variable                   | sendReport_1  | {#global.teams.$[*].id} | {#global.teams.$[*].name}
			""")
	void sourceListOfGivesEqualListsWhenThe2ReferencesHaveTheSameSourceList(String form, String reader, String first,
			String second) {
		SourceLists lists = SourceLists.of(ORDER);

		Optional<SourceList> ofTheFirst = lists.sourceListOf(reader, RunFixture.read(first));

		assertTrue(ofTheFirst.isPresent(), "the source list of " + first);
		assertEquals(ofTheFirst, lists.sourceListOf(reader, RunFixture.read(second)));
	}

	@ParameterizedTest(name = "{0}: {2} and {3}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			2 lists of 1 body                   | sendReport_1  | {#getTickets_1.rs.body.$.result[*].id} | {#getTickets_1.rs.body.$.users[*].id}
			2 nodes                             | sendReport_1  | {#getTickets_1.rs.body.$.result[*].id} | {#getUsers_1.rs.body.$.result[*].id}
			the request and the response        | sendReport_1  | {#getTickets_1.rq.body.$.result[*].id} | {#getTickets_1.rs.body.$.result[*].id}
			a filter and the full list          | sendReport_1  | {#getTickets_1.rs.body.$.result[?(@.state == 'open')].id} | {#getTickets_1.rs.body.$.result[*].title}
			2 filters                           | sendReport_1  | {#getTickets_1.rs.body.$.result[?(@.state == 'open')].id} | {#getTickets_1.rs.body.$.result[?(@.state == 'new')].id}
			a slice and the full list           | sendReport_1  | {#getTickets_1.rs.body.$.result[0:2].id} | {#getTickets_1.rs.body.$.result[*].id}
			2 slices                            | sendReport_1  | {#getTickets_1.rs.body.$.result[0:2].id} | {#getTickets_1.rs.body.$.result[1:3].id}
			the list and a list in its element  | sendReport_1  | {#getTickets_1.rs.body.$.result[*].id} | {#getTickets_1.rs.body.$.result[0].tags[*].id}
			the rounds of 2 LOOPs               | sendReport_1  | {#createCI_1[*].rs.body.$.id} | {#report_1[*].rs.body.$.id}
			the rounds and the list of the LOOP | sendReport_1  | {#createCI_1[*].rs.body.$.id} | {#getTickets_1.rs.body.$.result[*].id}
			the inner LOOP in 2 rounds          | sendReport_1  | {#createPort_1[0][*].rs.body.$.id} | {#createPort_1[1][*].rs.body.$.id}
			the rounds of the outer and inner   | sendReport_1  | {#createPort_1[*][0].rs.body.$.id} | {#createPort_1[0][*].rs.body.$.id}
			the inner LOOP and the requests     | sendReport_1  | {#createPort_1[0][*].rs.body.$.id} | {#createCI_1[0][*].rs.body.$.id}
			a list in 2 rounds                  | sendReport_1  | {#createCI_1[0].rs.body.$.ports[*].id} | {#createCI_1[1].rs.body.$.ports[*].id}
			the requests of 2 nodes             | sendReport_1  | {#getTickets_1[*].rs.body.$.id} | {#getUsers_1[*].rs.body.$.id}
			the requests of 2 nodes of 1 LOOP   | closeTicket_1 | {#createCI_1[*].rs.body.$.id} | {#updateCI_1[*].rs.body.$.id}
			the requests and the inner LOOP     | closeTicket_1 | {#createCI_1[*].rs.body.$.id} | {#createPort_1[*].rs.body.$.id}
			the elements of 2 LOOPs             | checkPort_1   | {#loop_1.item.$.tags[*].id} | {#loop_2.item.$.tags[*].id}
			the element and the number of it    | report_1      | {#getTickets_1.rs.body.$.pages[{#loop_3.index}].rows[*].id} | {#getTickets_1.rs.body.$.pages[0].rows[*].id}
			2 global variables                  | sendReport_1  | {#global.teams.$[*].id} | {#global.users.$[*].id}
			the start data and a response       | sendReport_1  | {#webhook.body.$.tickets[*].id} | {#getTickets_1.rs.body.$.tickets[*].id}
			""")
	void sourceListOfGivesDifferentListsWhenThe2ReferencesHaveDifferentSourceLists(String form, String reader,
			String first, String second) {
		SourceLists lists = SourceLists.of(ORDER);

		Optional<SourceList> ofTheFirst = lists.sourceListOf(reader, RunFixture.read(first));
		Optional<SourceList> ofTheSecond = lists.sourceListOf(reader, RunFixture.read(second));

		assertAll(() -> assertTrue(ofTheFirst.isPresent(), "the source list of " + first),
				() -> assertTrue(ofTheSecond.isPresent(), "the source list of " + second),
				() -> assertNotEquals(ofTheFirst, ofTheSecond));
	}

	/// A name in quotes can have the characters of a selector.
	@ParameterizedTest(name = "{1}, from {0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			sendReport_1  | {#getTickets_1.rs.body.$.id}
			sendReport_1  | {#getTickets_1.rs.body.$}
			sendReport_1  | {#getTickets_1.rs.body.$.result}
			sendReport_1  | {#getTickets_1.rs.body.$.result[0].id}
			sendReport_1  | {#getTickets_1.rs.body.$.result[-1].id?}
			sendReport_1  | {#getTickets_1.rs.body.$['result[*]'].id}
			sendReport_1  | {#getTickets_1.rs.header.$.Location}
			sendReport_1  | {#getTickets_1.rs.status}
			sendReport_1  | {#getTickets_1.failed}
			sendReport_1  | {#getTickets_1[0].rs.body.$.id}
			sendReport_1  | {#createCI_1[0].rs.body.$.id}
			sendReport_1  | {#createCI_1[-1].failed}
			sendReport_1  | {#createPort_1[0][-1].rs.body.$.id}
			sendReport_1  | {#script_1[0].result.$.id}
			report_1      | {#createCI_1[{#loop_3.index}].rs.body.$.id}
			report_1      | {#getTickets_1.rs.body.$.result[{#loop_3.index}].id}
			closeTicket_1 | {#createCI_1.rs.body.$.id}
			closeTicket_1 | {#script_1.result}
			closeTicket_1 | {#loop_1.item.$.id}
			closeTicket_1 | {#loop_1.item}
			closeTicket_1 | {#loop_1.index}
			sendReport_1  | {#webhook.query.$.state}
			sendReport_1  | {#global.team}
			""")
	void sourceListOfGivesNoneWhenTheReferenceNamesOnly1Value(String reader, String reference) {
		assertEquals(Optional.empty(), SourceLists.of(ORDER).sourceListOf(reader, RunFixture.read(reference)));
	}

	/// The check of a workflow names each error of the order itself.
	@Test
	void sourceListOfThrowsNoExceptionWhenTheOrderIsIncorrect() {
		SourceLists lists = SourceLists
			.of(List.of(new Step("getTickets_1"), new Step("getTickets_1"), new Loop("loop_1", List.of())));

		assertDoesNotThrow(
				() -> lists.sourceListOf("sendReport_1", RunFixture.read("{#createCI_1[*].rs.body.$.ports[*].id}")));
		assertTrue(lists.sourceListOf("sendReport_1", RunFixture.read("{#getTickets_1.rs.body.$.result[*].id}")).isPresent(),
				"the source list of a node with 2 places");
	}

	/// A filter can hold a credential.
	@Test
	void sourceListShowsNoPartOfTheReferenceWhenItsTextFormIsWritten() {
		String marker = "ocMarker" + UUID.randomUUID().toString().replace("-", "");
		WorkflowReference reference = RunFixture
			.read("{#getTickets_1.rs.body.$." + marker + "[?(@.key == '" + marker + "')].id}");

		SourceList list = SourceLists.of(ORDER).sourceListOf("sendReport_1", reference).orElseThrow();

		assertFalse(list.toString().contains(marker), "the text form holds a part of the reference");
	}

}
