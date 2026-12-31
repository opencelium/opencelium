package io.opencelium.execution.testsupport.fixture;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.execution.data.RunStart;
import io.opencelium.execution.data.WebhookRequest;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.PathLimits;

/**
 * The data that the engine gives a run at its start. Without another call, the run has no start data, no global variable
 * and no item of a connector, its workflow has no LOOP, and its limits are the defaults. The start gets each map of the
 * caller and no copy of it.
 */
public final class RunStartFixture {

	private final Map<String, List<String>> references;

	private final Map<String, List<String>> elementReferences = new HashMap<>();

	private final Map<String, Map<String, String>> publicValues = new HashMap<>();

	private final Map<String, Supplier<String>> secretVariables = new HashMap<>();

	private PathLimits limits = RunFixture.DEFAULT_LIMITS;

	private List<OrderEntry> order = RunFixture.ORDER_WITHOUT_A_LOOP;

	private Optional<WebhookRequest> webhook = Optional.empty();

	/** The global variables of {@link #withGlobalVariable}, until a caller gives its own map. */
	private final Map<String, Object> singleGlobalVariables = new HashMap<>();

	private Map<String, ?> globalVariables = singleGlobalVariables;

	private RunStartFixture(Map<String, List<String>> references) {
		this.references = references;
	}

	/** The start of a run in which no node has a reference. */
	public static RunStartFixture aStart() {
		return aStart(Map.of());
	}

	/** @param references the text of each reference of the last node; no other node has a reference */
	public static RunStartFixture aStart(String... references) {
		return aStart(Map.of(RunFixture.READER, List.of(references)));
	}

	/** @param references the text of each reference of each node, by the alias of the node */
	public static RunStartFixture aStart(Map<String, List<String>> references) {
		return new RunStartFixture(references);
	}

	public RunStartFixture withLimits(PathLimits limits) {
		this.limits = limits;
		return this;
	}

	/** @param order the order of the workflow, for example {@link RunFixture#ORDER_WITH_LOOPS} */
	public RunStartFixture withOrder(List<OrderEntry> order) {
		this.order = order;
		return this;
	}

	/**
	 * The preparation also names {@code failed} of each node whose rounds or requests are the source list, so a test must
	 * give this reference too.
	 */
	public RunStartFixture withElementReferences(String alias, String... references) {
		elementReferences.put(alias, List.of(references));
		return this;
	}

	/** A webhook with this request started the run. */
	public RunStartFixture withWebhook(WebhookRequest webhook) {
		this.webhook = Optional.of(webhook);
		return this;
	}

	/** The run has 1 more global variable that is not secret. */
	public RunStartFixture withGlobalVariable(String name, Object value) {
		singleGlobalVariables.put(name, value);
		return this;
	}

	/** The run has only these global variables that are not secret. */
	public RunStartFixture withGlobalVariables(Map<String, ?> globalVariables) {
		this.globalVariables = globalVariables;
		return this;
	}

	/**
	 * The run has 1 more secret global variable. A second call with the same name changes the map that the run got.
	 *
	 * @param plaintext gives the plaintext, as the engine decrypts it for a question
	 */
	public RunStartFixture withSecretGlobalVariable(String name, Supplier<String> plaintext) {
		secretVariables.put(name, plaintext);
		return this;
	}

	/**
	 * @param alias the alias of a connector-operation node
	 * @param texts the text of each public item of its connector that has a value, by item name
	 */
	public RunStartFixture withPublicValues(String alias, Map<String, String> texts) {
		publicValues.put(alias, texts);
		return this;
	}

	/** @return the data as the run gets it */
	public RunStart build() {
		return new RunStart(limits, order, RunFixture.read(references), RunFixture.read(elementReferences), webhook,
				globalVariables, secretVariables, publicValues);
	}

	/** @return a run that starts with the data; no node has a result, and no LOOP has a round */
	public RunFixture run(EvaluationThreads evaluations) {
		return RunFixture.start(evaluations, build());
	}

}
