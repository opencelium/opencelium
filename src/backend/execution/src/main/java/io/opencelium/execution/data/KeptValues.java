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
 * Each operation holds the lock, so it must be short. The evaluation of a path is long, and the caller does it between
 * 2 operations. The last reader of a value can end in that time, so {@link #keep} must examine the readers again.
 */
final class KeptValues {

	private final ReadPlan plan;

	private final OpenRound run = new OpenRound();

	/** The close can come between the 2 or 3 operations of an end or a start: the later ones then do nothing. */
	private boolean closed;

	KeptValues(ReadPlan plan) {
		this.plan = plan;
	}

	synchronized void endReads(String reader, List<Integer> rounds) {
		OpenRound round = roundOf(reader, rounds);
		round.endReads(reader);
		plan.readsUntilNode(reader).forEach(read -> round.resultsOf(read).endReads());
	}

	synchronized void endReadsWithoutResult(String alias, List<Integer> rounds) {
		endReads(alias, rounds);
		endReadsInLoop(alias, roundOf(alias, rounds));
	}

	private void endReadsInLoop(String loop, OpenRound around) {
		plan.readsUntilLoop(loop).forEach(read -> around.resultsOf(read).endReads());
	}

	synchronized void startLoop(String loop, List<Integer> rounds, List<PathValue> elements) {
		if (closed) {
			return;
		}
		roundOf(loop, rounds).startLoop(loop, elements);
		plan.readsOfRounds(loop)
			.forEach(read -> resultsOf(read, loop, rounds).startLoop(selectedRounds(read, rounds), elements.size()));
	}

	synchronized void endRound(String loop, List<Integer> rounds) {
		int last = rounds.size() - 1;
		roundOf(loop, rounds.subList(0, last)).endRound(loop, rounds.get(last));
	}

	synchronized void endLoop(String loop, List<Integer> rounds) {
		OpenRound around = roundOf(loop, rounds);
		around.endLoop(loop);
		endReadsInLoop(loop, around);
	}

	synchronized List<NodeData> readsOf(String alias, List<Integer> rounds) {
		return stillRead(plan.resultsOfNode(alias), alias, rounds);
	}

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

	synchronized void keepFromStart(Map<DataKey, KeptResult> results) {
		results.forEach((key, result) -> run.resultsOf(plan.readOf(key)).keep(List.of(), result));
	}

	synchronized void keep(String alias, List<Integer> rounds, Map<DataKey, KeptResult> results) {
		if (closed) {
			return;
		}
		// The round of the node can have ended in the meantime. The error must come before the first result is kept.
		roundOf(alias, rounds);
		results.forEach((key, result) -> {
			NodeRead read = plan.readOf(key);
			resultsOf(read, alias, rounds).keep(selectedRounds(read, rounds), result);
		});
	}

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

	synchronized void checkOpen(String reader, List<Integer> rounds) {
		roundOf(reader, rounds).checkOpen(reader);
	}

	synchronized void close() {
		closed = true;
		run.delete();
	}

	synchronized void checkNotClosed() {
		if (closed) {
			throw new IllegalStateException("The run has ended, so it has no value.");
		}
	}

	synchronized Set<String> texts() {
		Set<String> texts = new HashSet<>();
		run.addTextsTo(texts);
		return texts;
	}

	private PathValue elementOf(String loop, String reader, List<Integer> rounds) {
		List<Integer> aroundLoop = rounds.subList(0, plan.loopsAround(loop).size());
		return roundOf(loop, aroundLoop).elementOf(loop, plan.roundOf(loop, reader, rounds));
	}

	private SelectedResults resultsOf(NodeRead read, String alias, List<Integer> rounds) {
		return roundAt(plan.loopsAround(alias).subList(0, read.commonLoops()), rounds).resultsOf(read);
	}

	private static List<Integer> selectedRounds(NodeRead read, List<Integer> rounds) {
		return List.copyOf(rounds.subList(read.commonLoops(), rounds.size()));
	}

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
