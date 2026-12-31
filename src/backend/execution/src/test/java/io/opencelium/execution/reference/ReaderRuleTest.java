package io.opencelium.execution.reference;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.StringJoiner;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.common.workflow.OrderEntry.If;
import io.opencelium.common.workflow.OrderEntry.Loop;
import io.opencelium.common.workflow.OrderEntry.Parallel;
import io.opencelium.common.workflow.OrderEntry.Script;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.reference.RoundSelector.EachRound;
import io.opencelium.execution.reference.RoundSelector.SameRound;
import io.opencelium.execution.reference.WorkflowReference.GlobalParam;
import io.opencelium.execution.reference.WorkflowReference.NodeData;
import io.opencelium.execution.reference.WorkflowReference.RoundElement;
import io.opencelium.execution.reference.WorkflowReference.RoundNumber;
import io.opencelium.execution.reference.WorkflowReference.ScriptResult;
import io.opencelium.execution.reference.WorkflowReference.StartData;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The reader is the node with the reference, and the order of the workflow says what it can read:
 * <ul>
 * <li>The request and the response of a node: when the reader is later in the order, but not in another branch of the
 * same IF or Parallel. The reference has 1 round selector for each LOOP around the node that is not around the
 * reader. A node that divides a list has more than 1 request, so nothing reads its request or its response without a
 * request selector. Only {@code failed} tells something about all its requests.</li>
 * <li>The result of a script node: by the same rule. Only a script node has a result, and it has no request and no
 * response.</li>
 * <li>The element and the number of a round: when the reader is in that LOOP.</li>
 * <li>The start data and a Global Param: always.</li>
 * </ul>
 * An index in a round selector or in a path is a reference to the number of a round, so the same rule applies to it.
 * <p>
 * Each test uses this order, if it does not give another one. The tests of the script nodes have an order of their own:
 * <pre>
 * getTickets_1
 * loop_1
 *   getTicket_1
 *   if_1        then: createCI_1, linkCI_1    else: updateCI_1
 *   loop_2
 *     addComment_1
 *   parallel_1  branch 0: notify_1, log_1     branch 1: mail_1, loop_4 (ping_1)
 *   closeTicket_1
 * loop_3
 *   report_1
 * sendReport_1
 * </pre>
 */
class ReaderRuleTest {

	private static final List<OrderEntry> ORDER = List.of(new Step("getTickets_1"),
			new Loop("loop_1", List.of(new Step("getTicket_1"),
					new If("if_1", List.of(new Step("createCI_1"), new Step("linkCI_1")),
							List.of(new Step("updateCI_1"))),
					new Loop("loop_2", List.of(new Step("addComment_1"))),
					new Parallel("parallel_1",
							List.of(List.of(new Step("notify_1"), new Step("log_1")),
									List.of(new Step("mail_1"), new Loop("loop_4", List.of(new Step("ping_1")))))),
					new Step("closeTicket_1"))),
			new Loop("loop_3", List.of(new Step("report_1"))), new Step("sendReport_1"));

	private static final Set<String> ALIASES = Set.of("getTickets_1", "loop_1", "getTicket_1", "if_1", "createCI_1",
			"linkCI_1", "updateCI_1", "loop_2", "addComment_1", "parallel_1", "notify_1", "log_1", "mail_1", "loop_4",
			"ping_1", "closeTicket_1", "loop_3", "report_1", "sendReport_1");

	/** The last column is the number of LOOPs around the node that are not around the reader. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			the next entry of the first list          | loop_1        | getTickets_1 | 0
			a node before the LOOP of the reader      | addComment_1  | getTickets_1 | 0
			an earlier node of the same LOOP          | closeTicket_1 | getTicket_1  | 0
			an earlier node, from an IF               | if_1          | getTicket_1  | 0
			an earlier node, from a LOOP in the LOOP  | addComment_1  | getTicket_1  | 0
			an earlier node of the same list then     | linkCI_1      | createCI_1   | 0
			a node of then, from after the IF         | closeTicket_1 | createCI_1   | 0
			a node of else, from after the IF         | closeTicket_1 | updateCI_1   | 0
			a node of then, from a LOOP after the IF  | addComment_1  | createCI_1   | 0
			an earlier node of the same branch        | log_1         | notify_1     | 0
			the same branch, from a LOOP in it        | ping_1        | mail_1       | 0
			a branch, from after the Parallel         | closeTicket_1 | notify_1     | 0
			a node of an inner LOOP, from the outer   | closeTicket_1 | addComment_1 | 1
			a node of a LOOP, from after the LOOP     | sendReport_1  | getTicket_1  | 1
			a node of a LOOP, from another LOOP       | report_1      | getTicket_1  | 1
			a node of 2 LOOPs, from after the 2 LOOPs | sendReport_1  | addComment_1 | 2
			a LOOP in a branch, from after all        | sendReport_1  | ping_1       | 2
			""")
	void examineGivesNoErrorWhenTheReaderIsAfterTheNode(String form, String reader, String alias, int rounds) {
		assertEquals(Set.of(), rule().examine(reader, responseOf(alias, rounds)));
	}

	/** The number of round selectors is correct for the place, so the place is the only error. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			a later node of the first list             | getTickets_1 | sendReport_1  | 0
			a node of a later LOOP                     | getTickets_1 | createCI_1    | 1
			the reader itself                          | getTicket_1  | getTicket_1   | 0
			a later node of the same LOOP              | getTicket_1  | closeTicket_1 | 0
			a node of then, from the IF                | if_1         | createCI_1    | 0
			a node of the body, from the LOOP          | loop_1       | getTicket_1   | 1
			a node of then, from else                  | updateCI_1   | createCI_1    | 0
			a node of else, from then                  | createCI_1   | updateCI_1    | 0
			an earlier branch of the Parallel          | mail_1       | notify_1      | 0
			a later branch of the Parallel             | notify_1     | mail_1        | 0
			another branch, from a LOOP in a branch    | ping_1       | log_1         | 0
			a LOOP in another branch                   | notify_1     | ping_1        | 1
			""")
	void examineGivesNotBeforeWhenTheReaderIsNotAfterTheNode(String form, String reader, String alias, int rounds) {
		assertEquals(Set.of(ReaderError.NOT_BEFORE), rule().examine(reader, responseOf(alias, rounds)));
	}

	/** The number of round selectors has no meaning for a node that the reader cannot read, so it gives no error. */
	@Test
	void examineGivesOnlyNotBeforeWhenALaterNodeIsInALoopAndTheReferenceHasNoRoundSelector() {
		assertEquals(Set.of(ReaderError.NOT_BEFORE), rule().examine("getTickets_1", responseOf("createCI_1", 0)));
	}

	/** The request of a node has the same rule as its response. */
	@ParameterizedTest(name = "{0}")
	@EnumSource(NodePart.class)
	void examineGivesNotBeforeForEachPartOfANodeOnlyWhenTheNodeIsLater(NodePart part) {
		NodeData data = new NodeData("getTicket_1", List.of(new EachRound()), part, path("$"), false);

		assertEquals(Set.of(ReaderError.NOT_BEFORE), rule().examine("getTickets_1", data));
		assertEquals(Set.of(), rule().examine("sendReport_1", data));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			none, from after the LOOP        | sendReport_1  | getTicket_1  | 0
			2, for 1 LOOP                    | sendReport_1  | getTicket_1  | 2
			none, from the outer LOOP        | closeTicket_1 | addComment_1 | 0
			2, from the outer LOOP           | closeTicket_1 | addComment_1 | 2
			1, for 2 LOOPs                   | sendReport_1  | addComment_1 | 1
			3, for 2 LOOPs                   | sendReport_1  | addComment_1 | 3
			1, in the same LOOP              | closeTicket_1 | getTicket_1  | 1
			1, from a LOOP in the same LOOP  | addComment_1  | getTicket_1  | 1
			1, for a node in no LOOP         | sendReport_1  | getTickets_1 | 1
			""")
	void examineGivesRoundSelectorCountWhenTheNumberOfRoundSelectorsIsWrong(String form, String reader, String alias,
			int rounds) {
		assertEquals(Set.of(ReaderError.ROUND_SELECTOR_COUNT), rule().examine(reader, responseOf(alias, rounds)));
	}

	/** The node {@code createCI_1} is in a LOOP, so its reference must still select a round. */
	@Test
	void examineGivesNoErrorWhenALaterNodeReadsFailedOfADividedNodeWithoutARequestSelector() {
		ReaderRule rule = ReaderRule.of(ALIASES, ORDER, Set.of("getTickets_1", "createCI_1"));

		assertEquals(Set.of(), rule.examine("sendReport_1", partOf("getTickets_1", 0, NodePart.FAILED)));
		assertEquals(Set.of(), rule.examine("sendReport_1", partOf("createCI_1", 1, NodePart.FAILED)));
		assertEquals(Set.of(ReaderError.ROUND_SELECTOR_COUNT),
				rule.examine("sendReport_1", partOf("createCI_1", 0, NodePart.FAILED)));
	}

	/** The node sends 1 request for each part of its list, so a reference without a request selector names no request. */
	@ParameterizedTest(name = "{0}")
	@EnumSource(value = NodePart.class, mode = EnumSource.Mode.EXCLUDE, names = "FAILED")
	void examineGivesRoundSelectorCountOnlyForTheDividedNodesWhenAReferenceHasNoRequestSelector(NodePart part) {
		ReaderRule rule = ReaderRule.of(ALIASES, ORDER, Set.of("getTickets_1", "createCI_1"));

		assertEquals(Set.of(ReaderError.ROUND_SELECTOR_COUNT),
				rule.examine("sendReport_1", partOf("getTickets_1", 0, part)));
		assertEquals(Set.of(ReaderError.ROUND_SELECTOR_COUNT),
				rule.examine("sendReport_1", partOf("createCI_1", 1, part)));
		assertEquals(Set.of(), rule.examine("sendReport_1", partOf("getTicket_1", 1, part)));
	}

	/**
	 * The request selector comes after the round selectors. Only {@code failed} has a value for all requests together, so
	 * only this part has 2 correct numbers.
	 */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			a node in no LOOP                       | sendReport_1  | getTickets_1 | 1 | 0 1
			a node in no LOOP, from a LOOP          | closeTicket_1 | getTickets_1 | 1 | 0 1
			a node in the LOOP of the reader        | closeTicket_1 | createCI_1   | 1 | 0 1
			a node of a LOOP, from after the LOOP   | sendReport_1  | createCI_1   | 2 | 1 2
			a node of a LOOP, from another LOOP     | report_1      | createCI_1   | 2 | 1 2
			a node of an inner LOOP, from the outer | closeTicket_1 | addComment_1 | 2 | 1 2
			a node of 2 LOOPs, from after the 2     | sendReport_1  | addComment_1 | 3 | 2 3
			""")
	void examineRequiresARequestSelectorForEachPartExceptFailedWhenTheNodeIsDivided(String form, String reader,
			String alias, String ofAPart, String ofFailed) {
		ReaderRule rule = ReaderRule.of(ALIASES, ORDER, Set.of("getTickets_1", "createCI_1", "addComment_1"));

		for (NodePart part : NodePart.values()) {
			assertEquals(part == NodePart.FAILED ? ofFailed : ofAPart, acceptedNumbers(rule, reader, alias, part),
					"the accepted numbers of selectors for " + part);
		}
	}

	private static String acceptedNumbers(ReaderRule rule, String reader, String alias, NodePart part) {
		StringJoiner accepted = new StringJoiner(" ");
		for (int selectors = 0; selectors <= 4; selectors++) {
			Set<ReaderError> errors = rule.examine(reader, partOf(alias, selectors, part));
			if (errors.isEmpty()) {
				accepted.add(String.valueOf(selectors));
			}
			else {
				assertEquals(Set.of(ReaderError.ROUND_SELECTOR_COUNT), errors, selectors + " selectors for " + part);
			}
		}
		return accepted.toString();
	}

	@Test
	void examineAcceptsARequestSelectorOnlyForTheDividedNodeWhenAnotherNodeHas1Request() {
		ReaderRule rule = ReaderRule.of(ALIASES, ORDER, Set.of("getTickets_1"));

		assertEquals(Set.of(), rule.examine("sendReport_1", responseOf("getTickets_1", 1)));
		assertEquals(Set.of(), rule.examine("sendReport_1", responseOf("createCI_1", 1)));
		assertEquals(Set.of(ReaderError.ROUND_SELECTOR_COUNT),
				rule.examine("sendReport_1", responseOf("createCI_1", 2)));
	}

	@Test
	void examineGivesOutsideLoopOnlyWhenTheReaderIsNotInTheLoopOfTheIndexInTheRequestSelector() {
		ReaderRule rule = ReaderRule.of(ALIASES, ORDER, Set.of("getTickets_1"));
		NodeData reference = new NodeData("getTickets_1", List.of(new SameRound("loop_3")), NodePart.RESPONSE_BODY,
				path("$.id"), false);

		assertEquals(Set.of(), rule.examine("report_1", reference));
		assertEquals(Set.of(ReaderError.OUTSIDE_LOOP), rule.examine("sendReport_1", reference));
	}

	@Test
	void examineGivesOnlyNotBeforeWhenTheDividedNodeIsLater() {
		ReaderRule rule = ReaderRule.of(ALIASES, ORDER, Set.of("sendReport_1"));

		assertEquals(Set.of(ReaderError.NOT_BEFORE), rule.examine("getTickets_1", responseOf("sendReport_1", 0)));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			the first node of the LOOP        | getTicket_1   | loop_1
			a node in an IF in the LOOP       | updateCI_1    | loop_1
			the outer LOOP, from the inner    | addComment_1  | loop_1
			the inner LOOP                    | addComment_1  | loop_2
			the outer LOOP, from its LOOP     | loop_2        | loop_1
			a LOOP in a branch                | ping_1        | loop_4
			""")
	void examineGivesNoErrorWhenTheReaderIsInTheLoop(String form, String reader, String loop) {
		assertEquals(Set.of(), rule().examine(reader, new RoundElement(loop, path("$.id"), false)));
		assertEquals(Set.of(), rule().examine(reader, new RoundNumber(loop, false)));
	}

	/** The last row names a node that is no LOOP, so no reader is in it. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			after the LOOP                    | sendReport_1  | loop_1
			before the LOOP                   | getTickets_1  | loop_1
			the LOOP itself                   | loop_1        | loop_1
			in another LOOP                   | report_1      | loop_1
			the inner LOOP, from the outer    | closeTicket_1 | loop_2
			another branch of the Parallel    | notify_1      | loop_4
			a node of the same LOOP           | closeTicket_1 | getTicket_1
			""")
	void examineGivesOutsideLoopWhenTheReaderIsNotInTheLoop(String form, String reader, String loop) {
		assertEquals(Set.of(ReaderError.OUTSIDE_LOOP),
				rule().examine(reader, new RoundElement(loop, path("$.id"), false)));
		assertEquals(Set.of(ReaderError.OUTSIDE_LOOP), rule().examine(reader, new RoundNumber(loop, false)));
	}

	/** Capital letters and small letters are different in an alias. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("referencesToAnUnknownNode")
	void examineGivesUnknownNodeWhenTheWorkflowHasNoNodeWithTheAlias(String form, WorkflowReference reference) {
		assertEquals(Set.of(ReaderError.UNKNOWN_NODE), rule().examine("report_1", reference));
	}

	static Stream<Arguments> referencesToAnUnknownNode() {
		return Stream.of(arguments("a response", responseOf("getTickets_9", 0)),
				arguments("a response with a round selector", responseOf("getTickets_9", 1)),
				arguments("other capital letters", responseOf("gettickets_1", 0)),
				arguments("an element", new RoundElement("loop_9", path("$.id"), false)),
				arguments("a number", new RoundNumber("loop_9", false)),
				arguments("an index in a round selector", new NodeData("getTicket_1", List.of(new SameRound("loop_9")),
						NodePart.RESPONSE_BODY, path("$.id"), false)),
				arguments("an index in a path", responseWithPath("getTickets_1", path("$[{#loop_9.index}]", "loop_9"))));
	}

	/** The reader is after the block, and the number of round selectors is correct. */
	@ParameterizedTest(name = "{0}")
	@CsvSource({ "closeTicket_1, if_1", "closeTicket_1, parallel_1", "closeTicket_1, loop_2", "sendReport_1, loop_1" })
	void examineGivesNoRequestWhenTheReferenceReadsTheResponseOfABlock(String reader, String block) {
		assertEquals(Set.of(ReaderError.NO_REQUEST), rule().examine(reader, responseOf(block, 0)));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "getTickets_1", "loop_1", "createCI_1", "ping_1", "sendReport_1" })
	void examineGivesNoErrorForTheStartDataAndAGlobalParamWhenTheReaderIsAtEachPlace(String reader) {
		assertEquals(Set.of(), rule().examine(reader, new StartData(StartPart.BODY, path("$.id"), false)));
		assertEquals(Set.of(), rule().examine(reader, new GlobalParam("limit", path("$"), false)));
	}

	/** The reader is in {@code loop_3}, which is the LOOP of each index. */
	@Test
	void examineGivesNoErrorWhenTheReaderIsInTheLoopOfEachIndex() {
		NodeData inTheRoundSelector = new NodeData("addComment_1", List.of(new SameRound("loop_3"), new EachRound()),
				NodePart.RESPONSE_BODY, path("$.id"), false);
		NodeData inThePath = responseWithPath("getTickets_1", path("$.result[{#loop_3.index}].id", "loop_3"));

		assertEquals(Set.of(), rule().examine("report_1", inTheRoundSelector));
		assertEquals(Set.of(), rule().examine("report_1", inThePath));
	}

	/** The reader is after {@code loop_1} and in no LOOP. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("referencesWithTheIndexOfLoop1")
	void examineGivesOutsideLoopWhenTheReaderIsNotInTheLoopOfAnIndex(String form, WorkflowReference reference) {
		assertEquals(Set.of(ReaderError.OUTSIDE_LOOP), rule().examine("sendReport_1", reference));
	}

	static Stream<Arguments> referencesWithTheIndexOfLoop1() {
		ReferencePath path = path("$[{#loop_1.index}]", "loop_1");
		return Stream.of(
				arguments("in a round selector", new NodeData("getTicket_1", List.of(new SameRound("loop_1")),
						NodePart.RESPONSE_BODY, path("$.id"), false)),
				arguments("in the path of a response", responseWithPath("getTickets_1", path)),
				arguments("in the path of the start data", new StartData(StartPart.BODY, path, false)),
				arguments("in the path of a Global Param", new GlobalParam("teams", path, false)));
	}

	/** The node is later than the reader, and the workflow has no {@code loop_9}. */
	@Test
	void examineGivesEachErrorWhenTheNodeAndTheIndexAreIncorrect() {
		assertEquals(Set.of(ReaderError.NOT_BEFORE, ReaderError.UNKNOWN_NODE), rule().examine("getTickets_1",
				responseWithPath("sendReport_1", path("$[{#loop_9.index}]", "loop_9"))));
	}

	/** An optional reference permits a missing value, not a wrong place. */
	@Test
	void examineGivesNotBeforeWhenAReferenceToALaterNodeIsOptional() {
		assertEquals(Set.of(ReaderError.NOT_BEFORE), rule().examine("getTickets_1",
				new NodeData("sendReport_1", List.of(), NodePart.RESPONSE_BODY, path("$.id"), true)));
	}

	/** The check of the order gives the error of {@code lost_1}, so its place gives no second error. */
	@Test
	void examineGivesOnlyUnknownNodeWhenTheOrderDoesNotNameTheReaderOrTheNode() {
		Set<String> aliases = new HashSet<>(ALIASES);
		aliases.add("lost_1");
		ReaderRule rule = ReaderRule.of(aliases, ORDER, Set.of());

		assertEquals(Set.of(), rule.examine("sendReport_1", responseOf("lost_1", 0)));
		assertEquals(Set.of(), rule.examine("lost_1", responseOf("getTickets_1", 0)));
		assertEquals(Set.of(), rule.examine("lost_1", new RoundElement("loop_1", path("$.id"), false)));
		assertEquals(Set.of(ReaderError.UNKNOWN_NODE), rule.examine("lost_1", responseOf("getTickets_9", 0)));
	}

	/** The check of the order gives the error of the second entry. */
	@Test
	void examineUsesTheFirstEntryWhenTheOrderNamesANode2Times() {
		ReaderRule rule = ReaderRule.of(Set.of("getTickets_1", "sendReport_1"),
				List.of(new Step("getTickets_1"), new Step("sendReport_1"), new Step("getTickets_1")), Set.of());

		assertEquals(Set.of(), rule.examine("sendReport_1", responseOf("getTickets_1", 0)));
		assertEquals(Set.of(ReaderError.NOT_BEFORE), rule.examine("getTickets_1", responseOf("sendReport_1", 0)));
	}

	/** The reader can also be a script node, because a text of its inputs can hold a reference. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			a script before the reader                | sendReport_1  | script_1 | 0
			a script before the LOOP of the reader    | getTicket_1   | script_1 | 0
			a script, from another script             | script_2      | script_1 | 0
			a script in the same LOOP                 | closeTicket_1 | script_2 | 0
			a script of then, from after the IF       | closeTicket_1 | script_3 | 0
			a script of a branch, from after all      | sendReport_1  | script_4 | 1
			a script in a LOOP, from after the LOOP   | sendReport_1  | script_2 | 1
			""")
	void examineGivesNoErrorWhenTheReaderIsAfterTheScript(String form, String reader, String script, int rounds) {
		assertEquals(Set.of(), ruleWithScripts().examine(reader, resultOf(script, rounds)));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			a later script                            | getTickets_1  | script_1 | 0
			the reader itself                         | script_1      | script_1 | 0
			a script in a later LOOP                  | getTickets_1  | script_2 | 1
			a script of then, from the IF             | if_1          | script_3 | 0
			a script of then, from else               | updateCI_1    | script_3 | 0
			a script of another branch                | notify_1      | script_4 | 0
			""")
	void examineGivesNotBeforeWhenTheReaderIsNotAfterTheScript(String form, String reader, String script, int rounds) {
		assertEquals(Set.of(ReaderError.NOT_BEFORE), ruleWithScripts().examine(reader, resultOf(script, rounds)));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			none, from after the LOOP                 | sendReport_1  | script_2 | 0
			2, for 1 LOOP                             | sendReport_1  | script_2 | 2
			1, in the same LOOP                       | closeTicket_1 | script_2 | 1
			1, for a script in no LOOP                | sendReport_1  | script_1 | 1
			""")
	void examineGivesRoundSelectorCountWhenAResultHasAWrongNumberOfRoundSelectors(String form, String reader,
			String script, int rounds) {
		assertEquals(Set.of(ReaderError.ROUND_SELECTOR_COUNT),
				ruleWithScripts().examine(reader, resultOf(script, rounds)));
	}

	/** The reader is after the node, and the number of round selectors is correct. */
	@ParameterizedTest(name = "{1}")
	@CsvSource({ "sendReport_1, getTickets_1", "sendReport_1, loop_1", "closeTicket_1, getTicket_1", "closeTicket_1, if_1",
			"closeTicket_1, parallel_1" })
	void examineGivesNoResultWhenTheReferenceReadsTheResultOfANodeThatIsNoScript(String reader, String alias) {
		assertEquals(Set.of(ReaderError.NO_RESULT), ruleWithScripts().examine(reader, resultOf(alias, 0)));
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource(NodePart.class)
	void examineGivesNoRequestWhenTheReferenceReadsTheRequestOrTheResponseOfAScript(NodePart part) {
		NodeData data = new NodeData("script_1", List.of(), part, path("$"), false);

		assertEquals(Set.of(ReaderError.NO_REQUEST), ruleWithScripts().examine("sendReport_1", data));
	}

	@Test
	void examineGivesNoErrorWhenAScriptReadsTheResponseOfANodeBeforeItAndTheElementOfItsRound() {
		assertEquals(Set.of(), ruleWithScripts().examine("script_1", responseOf("getTickets_1", 0)));
		assertEquals(Set.of(), ruleWithScripts().examine("script_2", responseOf("getTicket_1", 0)));
		assertEquals(Set.of(),
				ruleWithScripts().examine("script_2", new RoundElement("loop_1", path("$.id"), false)));
	}

	@Test
	void examineGivesTheErrorWhenAScriptReadsALaterNodeOrTheElementOfALoopThatIsNotAroundIt() {
		assertEquals(Set.of(ReaderError.NOT_BEFORE),
				ruleWithScripts().examine("script_1", responseOf("sendReport_1", 0)));
		assertEquals(Set.of(ReaderError.OUTSIDE_LOOP),
				ruleWithScripts().examine("script_1", new RoundElement("loop_1", path("$.id"), false)));
	}

	/** Capital letters and small letters are different in an alias. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "script_9", "Script_1" })
	void examineGivesUnknownNodeWhenTheReferenceReadsTheResultOfAnUnknownNode(String alias) {
		assertEquals(Set.of(ReaderError.UNKNOWN_NODE), ruleWithScripts().examine("sendReport_1", resultOf(alias, 0)));
	}

	/** The index is 1 time in a round selector and 1 time in the path. The last reader is in {@code loop_1}. */
	@Test
	void examineGivesOutsideLoopOnlyWhenTheReaderIsNotInTheLoopOfAnIndexOfAResult() {
		ScriptResult inTheRoundSelector = new ScriptResult("script_2", List.of(new SameRound("loop_1")), path("$"), false);
		ScriptResult inThePath = new ScriptResult("script_1", List.of(), path("$[{#loop_1.index}]", "loop_1"), false);

		assertEquals(Set.of(ReaderError.OUTSIDE_LOOP), ruleWithScripts().examine("sendReport_1", inTheRoundSelector));
		assertEquals(Set.of(ReaderError.OUTSIDE_LOOP), ruleWithScripts().examine("sendReport_1", inThePath));
		assertEquals(Set.of(), ruleWithScripts().examine("closeTicket_1", inThePath));
	}

	private static ReaderRule rule() {
		return ReaderRule.of(ALIASES, ORDER, Set.of());
	}

	/**
	 * The rule for this order:
	 * <pre>
	 * getTickets_1
	 * script_1
	 * loop_1
	 *   getTicket_1
	 *   script_2
	 *   if_1        then: script_3      else: updateCI_1
	 *   parallel_1  branch 0: script_4  branch 1: notify_1
	 *   closeTicket_1
	 * sendReport_1
	 * </pre>
	 */
	private static ReaderRule ruleWithScripts() {
		return ReaderRule.of(
				Set.of("getTickets_1", "script_1", "loop_1", "getTicket_1", "script_2", "if_1", "script_3", "updateCI_1",
						"parallel_1", "script_4", "notify_1", "closeTicket_1", "sendReport_1"),
				List.of(new Step("getTickets_1"), new Script("script_1"),
						new Loop("loop_1",
								List.of(new Step("getTicket_1"), new Script("script_2"),
										new If("if_1", List.of(new Script("script_3")), List.of(new Step("updateCI_1"))),
										new Parallel("parallel_1",
												List.of(List.of(new Script("script_4")), List.of(new Step("notify_1")))),
										new Step("closeTicket_1"))),
						new Step("sendReport_1")),
				Set.of());
	}

	/** A reference to the result of a script, with the round selector {@code [*]} the number of times. */
	private static ScriptResult resultOf(String alias, int rounds) {
		return new ScriptResult(alias, Collections.nCopies(rounds, new EachRound()), path("$.open"), false);
	}

	/** A reference to the response of a node, with the round selector {@code [*]} the number of times. */
	private static NodeData responseOf(String alias, int rounds) {
		return partOf(alias, rounds, NodePart.RESPONSE_BODY);
	}

	private static NodeData partOf(String alias, int rounds, NodePart part) {
		return new NodeData(alias, Collections.nCopies(rounds, new EachRound()), part, path("$.id"), false);
	}

	/** A reference to the response of a node, without a round selector. */
	private static NodeData responseWithPath(String alias, ReferencePath path) {
		return new NodeData(alias, List.of(), NodePart.RESPONSE_BODY, path, false);
	}

	private static ReferencePath path(String text, String... indexLoops) {
		return new ReferencePath(text, List.of(indexLoops));
	}

}
