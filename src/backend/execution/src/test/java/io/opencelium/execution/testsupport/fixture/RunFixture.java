package io.opencelium.execution.testsupport.fixture;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.common.workflow.OrderEntry.If;
import io.opencelium.common.workflow.OrderEntry.Loop;
import io.opencelium.common.workflow.OrderEntry.Parallel;
import io.opencelium.common.workflow.OrderEntry.Script;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.data.ExecutionData;
import io.opencelium.execution.data.NodeRequest;
import io.opencelium.execution.data.RunStart;
import io.opencelium.execution.ocel.ElementViews;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.ocel.ValueAnswer;
import io.opencelium.execution.ocel.ValueQuestion.ItemValue;
import io.opencelium.execution.ocel.ValueQuestion.ReferenceValue;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.path.ReceivedResponse;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.reference.WorkflowReference.Found;

/**
 * 1 run of a workflow, in which this class has the role of the engine: it makes the execution data at the start with
 * the references of each node, it writes the result of each node that ends, and it asks for the value of a reference or
 * of an item. {@link RunStartFixture} starts a run that also has start data, global variables or items of a connector.
 * <p>
 * For a node in a LOOP, the engine gives the numbers of its current rounds, from the outer LOOP to the inner LOOP. For
 * example, {@code [1, 0]} is the first round of the inner LOOP in the second round of the outer LOOP. A method without
 * rounds is for a node outside a LOOP, for which the engine gives an empty list.
 */
public final class RunFixture {

	/** The defaults of the 3 installation settings. */
	public static final PathLimits DEFAULT_LIMITS = new PathLimits(20, 5, 1000);

	/**
	 * The order of a workflow without a LOOP, for each test that gives no order. It names each node of these tests, and a
	 * test writes only the ends of the nodes that it uses.
	 * <pre>
	 * login_1, createCI_1, getCI_1, getCI_2, getCIs_1, updateCI_1, deleteCI_1, large_1, deep_1
	 * if_1          then: skipped_1
	 * parallel_1    16 branches: branch_0 to branch_15
	 * reader_2, reader_1
	 * </pre>
	 */
	static final List<OrderEntry> ORDER_WITHOUT_A_LOOP = List.of(new Step("login_1"), new Step("createCI_1"),
			new Step("getCI_1"), new Step("getCI_2"), new Step("getCIs_1"), new Step("updateCI_1"),
			new Step("deleteCI_1"), new Step("large_1"), new Step("deep_1"),
			new If("if_1", List.of(new Step("skipped_1")), List.of()),
			new Parallel("parallel_1",
					IntStream.range(0, 16).mapToObj(i -> List.<OrderEntry>of(new Step("branch_" + i))).toList()),
			new Step("reader_2"), new Step("reader_1"));

	/**
	 * The order of a workflow with a LOOP in a LOOP. A test writes only the ends of the nodes that it uses.
	 * <pre>
	 * getCIs_1
	 * loop_1
	 *   createCI_1
	 *   if_1        then: updateCI_1, loop_2 (createPort_1, checkPort_1)
	 *   parallel_1  branch 0: tagCI_1     branch 1: mailCI_1
	 *   closeCI_1
	 * if_2          then: loop_3 (report_1)
	 * reader_1
	 * </pre>
	 */
	public static final List<OrderEntry> ORDER_WITH_LOOPS = List.of(new Step("getCIs_1"),
			new Loop("loop_1", List.of(new Step("createCI_1"),
					new If("if_1",
							List.of(new Step("updateCI_1"),
									new Loop("loop_2", List.of(new Step("createPort_1"), new Step("checkPort_1")))),
							List.of()),
					new Parallel("parallel_1", List.of(List.of(new Step("tagCI_1")), List.of(new Step("mailCI_1")))),
					new Step("closeCI_1"))),
			new If("if_2", List.of(new Loop("loop_3", List.of(new Step("report_1")))), List.of()),
			new Step("reader_1"));

	/**
	 * The order of a workflow with a script outside each LOOP, in a LOOP and in a LOOP in a LOOP. A test writes only the ends
	 * of the nodes that it uses.
	 * <pre>
	 * getCIs_1
	 * script_1
	 * loop_1
	 *   createCI_1
	 *   script_2
	 *   loop_2
	 *     script_3
	 *   closeCI_1
	 * loop_3
	 *   report_1
	 * reader_2, reader_1
	 * </pre>
	 */
	public static final List<OrderEntry> ORDER_WITH_SCRIPTS = List.of(new Step("getCIs_1"), new Script("script_1"),
			new Loop("loop_1",
					List.of(new Step("createCI_1"), new Script("script_2"),
							new Loop("loop_2", List.of(new Script("script_3"))), new Step("closeCI_1"))),
			new Loop("loop_3", List.of(new Step("report_1"))), new Step("reader_2"), new Step("reader_1"));

	/** The request of a node that ends in a test about its response only. */
	private static final NodeRequest REQUEST_WITHOUT_A_PART = RequestFixture.request("{}");

	/** The last node of the workflow, which reads the results of the other nodes. */
	static final String READER = "reader_1";

	private final ExecutionData data;

	private RunFixture(ExecutionData data) {
		this.data = data;
	}

	/**
	 * @param references the text of each reference of the last node; no other node has a reference
	 * @return a run of a workflow without a LOOP that starts with the limits; no node has a result
	 */
	public static RunFixture start(EvaluationThreads evaluations, PathLimits limits, String... references) {
		return start(evaluations, limits, Map.of(READER, List.of(references)));
	}

	/**
	 * @param references the text of each reference of each node, by the alias of the node
	 * @return a run of a workflow without a LOOP that starts with the limits; no node has a result
	 */
	public static RunFixture start(EvaluationThreads evaluations, PathLimits limits,
			Map<String, List<String>> references) {
		return start(evaluations, limits, ORDER_WITHOUT_A_LOOP, references);
	}

	/**
	 * @param order      the order of the workflow, for example {@link #ORDER_WITH_LOOPS}
	 * @param references the text of each reference of each node, by the alias of the node
	 * @return a run that starts with the limits; no node has a result, and no LOOP has a round
	 */
	public static RunFixture start(EvaluationThreads evaluations, PathLimits limits, List<OrderEntry> order,
			Map<String, List<String>> references) {
		return start(evaluations,
				new RunStart(limits, order, read(references), Map.of(), Optional.empty(), Map.of(), Map.of(),
						Map.of()));
	}

	/** @return a run that starts with the data; no node has a result, and no LOOP has a round */
	public static RunFixture start(EvaluationThreads evaluations, RunStart start) {
		return new RunFixture(new ExecutionData(evaluations, start));
	}

	/** The node ends with a response. */
	public RunFixture nodeEnds(String alias, ReceivedResponse response) {
		return nodeEnds(alias, List.of(), response);
	}

	/** The node ends with a response in its current rounds. */
	public RunFixture nodeEnds(String alias, List<Integer> rounds, ReceivedResponse response) {
		return nodeEnds(alias, rounds, REQUEST_WITHOUT_A_PART, response);
	}

	/** The node ends with a response to its request. */
	public RunFixture nodeEnds(String alias, NodeRequest request, ReceivedResponse response) {
		return nodeEnds(alias, List.of(), request, response);
	}

	/** The node ends with a response to its request in its current rounds. */
	public RunFixture nodeEnds(String alias, List<Integer> rounds, NodeRequest request, ReceivedResponse response) {
		data.nodeEnded(alias, rounds, request, response);
		return this;
	}

	/** The request of the node failed, and the node got this full response to it. */
	public RunFixture nodeFailsWithResponse(String alias, ReceivedResponse response) {
		return nodeFailsWithResponse(alias, List.of(), REQUEST_WITHOUT_A_PART, response);
	}

	/** The request of the node failed in its current rounds, and the node got this full response to it. */
	public RunFixture nodeFailsWithResponse(String alias, List<Integer> rounds, NodeRequest request,
			ReceivedResponse response) {
		data.nodeFailedWithResponse(alias, rounds, request, response);
		return this;
	}

	/** The node ends, and it got no response to its request. */
	public RunFixture nodeEndsWithoutResponse(String alias) {
		return nodeEndsWithoutResponse(alias, List.of());
	}

	/** The node ends in its current rounds, and it got no response to its request. */
	public RunFixture nodeEndsWithoutResponse(String alias, List<Integer> rounds) {
		data.nodeEndedWithoutResponse(alias, rounds, REQUEST_WITHOUT_A_PART);
		return this;
	}

	/** The node ends, and it got no response to this request. */
	public RunFixture nodeEndsWithoutResponse(String alias, NodeRequest request) {
		data.nodeEndedWithoutResponse(alias, List.of(), request);
		return this;
	}

	public RunFixture requestEnds(String alias, List<Integer> rounds, int number, ReceivedResponse response) {
		return requestEnds(alias, rounds, number, REQUEST_WITHOUT_A_PART, response);
	}

	public RunFixture requestEnds(String alias, List<Integer> rounds, int number, NodeRequest request,
			ReceivedResponse response) {
		data.requestEnded(alias, rounds, number, request, response, false);
		return this;
	}

	/** {@code response} is {@code null} when no later node can read one, for example after a timeout. */
	public RunFixture requestFails(String alias, List<Integer> rounds, int number, NodeRequest request,
			@Nullable ReceivedResponse response) {
		data.requestEnded(alias, rounds, number, request, response, true);
		return this;
	}

	/** {@code requests} is the number of the requests that ended, also the failed ones. */
	public RunFixture dividedNodeEnds(String alias, List<Integer> rounds, int requests, boolean failed) {
		data.dividedNodeEnded(alias, rounds, requests, failed);
		return this;
	}

	/** The script node ends with a result, as a JSON text. */
	public RunFixture scriptEnds(String alias, String result) {
		return scriptEnds(alias, List.of(), result);
	}

	/** The script node ends with a result in its current rounds. */
	public RunFixture scriptEnds(String alias, List<Integer> rounds, String result) {
		data.scriptEnded(alias, rounds, result);
		return this;
	}

	/** The IF node has the result of its condition, or the node does not execute. */
	public RunFixture readsEnd(String alias) {
		return readsEnd(alias, List.of());
	}

	/** The same in the current rounds of the node. A LOOP that does not execute has no round. */
	public RunFixture readsEnd(String alias, List<Integer> rounds) {
		data.readsEnded(alias, rounds);
		return this;
	}

	/**
	 * The LOOP has its list, and its rounds can start.
	 *
	 * @param rounds the current rounds of the LOOPs around this LOOP
	 * @param items  the JSON text of the list, with 1 element for each round
	 */
	public RunFixture loopStarts(String loop, List<Integer> rounds, String items) {
		return loopStarts(loop, rounds, (List<?>) JsonFixture.valueOf(items));
	}

	/**
	 * The LOOP has its list, and its rounds can start.
	 *
	 * @param rounds the current rounds of the LOOPs around this LOOP
	 * @param items  the element of each round, for example the value of an answer
	 */
	public RunFixture loopStarts(String loop, List<Integer> rounds, List<?> items) {
		data.loopStarted(loop, rounds, items);
		return this;
	}

	/**
	 * All nodes in 1 round of the LOOP have ended.
	 *
	 * @param rounds the rounds of the LOOPs around this LOOP, and then the round that ended
	 */
	public RunFixture roundEnds(String loop, List<Integer> rounds) {
		data.roundEnded(loop, rounds);
		return this;
	}

	/**
	 * All rounds of the LOOP have ended.
	 *
	 * @param rounds the current rounds of the LOOPs around this LOOP
	 */
	public RunFixture loopEnds(String loop, List<Integer> rounds) {
		data.loopEnded(loop, rounds);
		return this;
	}

	/**
	 * @param reference the text of 1 correct reference, for example <code>{#createCI_1.rs.body.$.id}</code>
	 * @return the answer that the last node gets
	 */
	public ValueAnswer ask(String reference) {
		return ask(READER, reference);
	}

	/**
	 * @param reader    the alias of the node that asks
	 * @param reference the text of 1 correct reference
	 * @return the answer that the node gets
	 */
	public ValueAnswer ask(String reader, String reference) {
		return ask(reader, List.of(), reference);
	}

	/**
	 * @param reader    the alias of the node that asks
	 * @param rounds    the current rounds of the node
	 * @param reference the text of 1 correct reference
	 * @return the answer that the node gets
	 */
	public ValueAnswer ask(String reader, List<Integer> rounds, String reference) {
		return data.viewOf(reader, rounds).answer(new ReferenceValue(read(reference)));
	}

	public Optional<List<RunValues>> elementsOf(String reader, List<Integer> rounds) {
		return switch (data.elementsOf(reader, rounds)) {
			case ElementViews.OfEachElement(List<RunValues> views) -> Optional.of(views);
			case ElementViews.WithoutAList _ -> Optional.empty();
		};
	}

	/**
	 * @param reader the alias of the node that asks
	 * @param item   the name in a placeholder of an expression, for example {@code url}
	 * @return the answer that the node gets
	 */
	public ValueAnswer askItem(String reader, String item) {
		return askItem(reader, List.of(), item);
	}

	/**
	 * @param reader the alias of the node that asks
	 * @param rounds the current rounds of the node
	 * @param item   the name in a placeholder of an expression
	 * @return the answer that the node gets
	 */
	public ValueAnswer askItem(String reader, List<Integer> rounds, String item) {
		return data.viewOf(reader, rounds).answer(new ItemValue(item));
	}

	/** @return the execution data of the run, for a test that asks it in another way */
	public ExecutionData data() {
		return data;
	}

	static Map<String, List<WorkflowReference>> read(Map<String, List<String>> references) {
		Map<String, List<WorkflowReference>> read = new HashMap<>();
		references.forEach((reader, texts) -> read.put(reader, texts.stream().map(RunFixture::read).toList()));
		return read;
	}

	/** @return the reference that the text of 1 correct reference names */
	public static WorkflowReference read(String text) {
		if (WorkflowReference.readText(text).iterator().next() instanceof Found found) {
			return found.reference();
		}
		throw new IllegalArgumentException("This text is not a correct reference: " + text);
	}

}
