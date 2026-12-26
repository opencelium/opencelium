package io.opencelium.execution.data;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.execution.data.KeptResult.Single;
import io.opencelium.execution.path.PathValue;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.reference.WorkflowReference.GlobalParam;
import io.opencelium.execution.reference.WorkflowReference.NodeData;
import io.opencelium.execution.reference.WorkflowReference.RoundElement;
import io.opencelium.execution.reference.WorkflowReference.RoundNumber;
import io.opencelium.execution.reference.WorkflowReference.ScriptResult;
import io.opencelium.execution.reference.WorkflowReference.StartData;

/**
 * Holds what the nodes of 1 run read from the results of other nodes, from the lists of the LOOPs and from the data of
 * the start, each value until no node can read it again. {@link ReadPlan} says which end is the last one, and
 * {@link OpenRound} holds the values of a round.
 * <p>
 * The nodes of parallel branches and of parallel rounds use it at the same time on different threads. Each operation is
 * short and holds the 1 lock of the object, so an operation never sees a part of another one. The evaluation of a path is
 * long, and it is the work of the caller between 2 operations. The last reader of a value can end in that time, so
 * {@link #keep} examines the readers again.
 * <p>
 * In each operation, the rounds are the current rounds of the LOOPs around the node, from the outer LOOP to the inner
 * LOOP. Each operation throws an {@link IllegalStateException} when one of these rounds has ended or has not started, and
 * an {@link IllegalArgumentException} when the node has another number of LOOPs around it.
 * <p>
 * After {@link #close()}, each operation throws an {@link IllegalStateException} too. But the end of a node and the start
 * of a LOOP are 2 or 3 operations with an evaluation between them, and the close can come between them. So
 * {@link #readsOf}, {@link #readsOfScript}, {@link #keep} and {@link #startLoop}, which follow another operation, have no
 * effect then.
 */
final class KeptValues {

	private final ReadPlan plan;

	private final OpenRound run = new OpenRound();

	private boolean closed;

	KeptValues(ReadPlan plan) {
		this.plan = plan;
	}

	/**
	 * Ends the reads of a node, and deletes each value that no other node can read.
	 *
	 * @throws IllegalStateException when the reads of the node have ended in these rounds
	 */
	synchronized void endReads(String reader, List<Integer> rounds) {
		OpenRound round = roundOf(reader, rounds);
		round.endReads(reader);
		plan.readsUntilNode(reader).forEach(read -> round.resultsOf(read).endReads());
	}

	/**
	 * Ends the reads of a node as {@link #endReads} does. For a LOOP that does not execute, it also ends the reads of each
	 * node in the LOOP.
	 *
	 * @throws IllegalStateException when the reads of the node have ended in these rounds
	 */
	synchronized void endReadsWithoutResult(String alias, List<Integer> rounds) {
		endReads(alias, rounds);
		endReadsInLoop(alias, roundOf(alias, rounds));
	}

	private void endReadsInLoop(String loop, OpenRound around) {
		plan.readsUntilLoop(loop).forEach(read -> around.resultsOf(read).endReads());
	}

	/** @param elements the element of each round: a JSON text, or the limit that the text went above */
	synchronized void startLoop(String loop, List<Integer> rounds, List<PathValue> elements) {
		if (closed) {
			return;
		}
		roundOf(loop, rounds).startLoop(loop, elements);
		plan.readsOfRounds(loop)
			.forEach(read -> resultsOf(read, loop, rounds).startLoop(selectedRounds(read, rounds), elements.size()));
	}

	/**
	 * Deletes all values that only the nodes in 1 round of a LOOP read, and the element of the round.
	 *
	 * @param rounds the rounds around the LOOP, and then the round that ends
	 */
	synchronized void endRound(String loop, List<Integer> rounds) {
		int last = rounds.size() - 1;
		roundOf(loop, rounds.subList(0, last)).endRound(loop, rounds.get(last));
	}

	/**
	 * Deletes each value that only the nodes in the LOOP read.
	 *
	 * @throws IllegalStateException when the LOOP has ended or has not started
	 */
	synchronized void endLoop(String loop, List<Integer> rounds) {
		OpenRound around = roundOf(loop, rounds);
		around.endLoop(loop);
		endReadsInLoop(loop, around);
	}

	/** @return the references to the request and to the response of a node that ends, for which a node can still ask */
	synchronized List<NodeData> readsOf(String alias, List<Integer> rounds) {
		return stillRead(plan.resultsOfNode(alias), alias, rounds);
	}

	/** @return the references to the result of a script node that ends, for which a node can still ask */
	synchronized List<ScriptResult> readsOfScript(String alias, List<Integer> rounds) {
		return stillRead(plan.resultsOfScript(alias), alias, rounds);
	}

	private <R extends WorkflowReference> List<R> stillRead(Collection<R> references, String alias,
			List<Integer> rounds) {
		if (closed) {
			return List.of();
		}
		return references.stream().filter(reference -> {
			NodeRead read = plan.readOf(DataKey.ofKeptValue(reference));
			return resultsOf(read, alias, rounds).areRead(selectedRounds(read, rounds));
		}).toList();
	}

	/**
	 * Keeps the values of the start data and of the global variables, which no node and no LOOP changes.
	 *
	 * @param results the result for each reference to these data, by its key
	 */
	synchronized void keepFromStart(Map<DataKey, KeptResult> results) {
		results.forEach((key, result) -> run.resultsOf(plan.readOf(key)).keep(List.of(), result));
	}

	/**
	 * Keeps the results of a node, but no result whose last reader ended after {@link #readsOf} or {@link #readsOfScript}.
	 *
	 * @param results the result for each reference of that operation, by its key
	 */
	synchronized void keep(String alias, List<Integer> rounds, Map<DataKey, KeptResult> results) {
		if (closed) {
			return;
		}
		// The round of the node can have ended in the meantime. The error comes before the first result is kept.
		roundOf(alias, rounds);
		results.forEach((key, result) -> {
			NodeRead read = plan.readOf(key);
			resultsOf(read, alias, rounds).keep(selectedRounds(read, rounds), result);
		});
	}

	/**
	 * @param reader    the alias of the node with the reference
	 * @param reference the reference
	 * @return what the run has for the reference in these rounds
	 * @throws IllegalStateException when the reads of the node have ended in these rounds, or when the start of the run
	 *                               did not name the reference for the node
	 */
	synchronized KeptResult read(String reader, List<Integer> rounds, WorkflowReference reference) {
		checkOpen(reader, rounds);
		if (!plan.names(reader, reference)) {
			throw new IllegalStateException("The start of the run did not name this reference for the node.");
		}
		return switch (reference) {
			case NodeData _, ScriptResult _, StartData _, GlobalParam _ ->
				resultsOf(plan.readOf(DataKey.ofKeptValue(reference)), reader, rounds)
					.select(loop -> plan.roundOf(loop, reader, rounds));
			case RoundElement element -> new Single(elementOf(element.alias(), reader, rounds));
			case RoundNumber number -> new Single(new PathValue.Found(plan.roundOf(number.alias(), reader, rounds)));
		};
	}

	/**
	 * @param reader the alias of a node that asks for a value
	 * @throws IllegalStateException when the reads of the node have ended in these rounds
	 */
	synchronized void checkOpen(String reader, List<Integer> rounds) {
		roundOf(reader, rounds).checkOpen(reader);
	}

	/** Deletes all values, and gives the memory of their evaluations back. A second call has no effect. */
	synchronized void close() {
		closed = true;
		run.delete();
	}

	/** @throws IllegalStateException when the run has ended */
	synchronized void checkNotClosed() {
		if (closed) {
			throw new IllegalStateException("The run has ended, so it has no value.");
		}
	}

	/** @return a copy with each JSON text in this object, also a text that no node can read; a text can be a credential */
	synchronized Set<String> texts() {
		Set<String> texts = new HashSet<>();
		run.addTextsTo(texts);
		return texts;
	}

	private PathValue elementOf(String loop, String reader, List<Integer> rounds) {
		List<Integer> aroundLoop = rounds.subList(0, plan.loopsAround(loop).size());
		return roundOf(loop, aroundLoop).elementOf(loop, plan.roundOf(loop, reader, rounds));
	}

	/** @param alias the alias of the node with the result, of a reader, or of a LOOP with a selector */
	private SelectedResults resultsOf(NodeRead read, String alias, List<Integer> rounds) {
		return roundAt(plan.loopsAround(alias).subList(0, read.commonLoops()), rounds).resultsOf(read);
	}

	/** @return the rounds of the LOOPs that have a selector, as a copy: the caller can have a list that changes */
	private static List<Integer> selectedRounds(NodeRead read, List<Integer> rounds) {
		return List.copyOf(rounds.subList(read.commonLoops(), rounds.size()));
	}

	/** @return the round in which the node executes */
	private OpenRound roundOf(String alias, List<Integer> rounds) {
		List<String> loops = plan.loopsAround(alias);
		if (loops.size() != rounds.size()) {
			throw new IllegalArgumentException("A node has 1 current round for each LOOP around it.");
		}
		return roundAt(loops, rounds);
	}

	private OpenRound roundAt(List<String> loops, List<Integer> rounds) {
		checkNotClosed();
		OpenRound round = run;
		for (int i = 0; i < loops.size(); i++) {
			round = round.roundOf(loops.get(i), rounds.get(i));
		}
		return round;
	}

}
