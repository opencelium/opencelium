package io.opencelium.execution.data;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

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

	/** The close can come between the operations of an end or a start: the later ones then do nothing. */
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
			.forEach(read -> resultsOf(read, loop, rounds).setNumber(selectedRounds(read, rounds), elements.size()));
	}

	synchronized void endRequests(String alias, List<Integer> rounds, int requests) {
		if (closed) {
			return;
		}
		plan.resultsOfARequest(alias).keySet().forEach(key -> {
			NodeRead read = plan.readOf(key);
			resultsOf(read, alias, rounds).setNumber(selectedRounds(read, rounds), requests);
		});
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

	synchronized Map<DataKey, NodeData> readsOf(String alias, List<Integer> rounds) {
		return stillRead(plan.resultsOfNode(alias), alias, rounds);
	}

	synchronized Map<DataKey, NodeData> readsOfARequest(String alias, List<Integer> rounds, int request) {
		return stillRead(plan.resultsOfARequest(alias), alias, withTheRequest(rounds, request));
	}

	synchronized Map<DataKey, ScriptResult> readsOfScript(String alias, List<Integer> rounds) {
		return stillRead(plan.resultsOfScript(alias), alias, rounds);
	}

	private <R> Map<DataKey, R> stillRead(Map<DataKey, R> references, String alias, List<Integer> levels) {
		if (closed) {
			return Map.of();
		}
		Map<DataKey, R> stillRead = new HashMap<>();
		references.forEach((key, reference) -> {
			NodeRead read = plan.readOf(key);
			if (resultsOf(read, alias, levels).areRead(selectedRounds(read, levels))) {
				stillRead.put(key, reference);
			}
		});
		return stillRead;
	}

	/// A result that an earlier process of the run kept from this node in these rounds.
	synchronized void restore(String alias, List<Integer> rounds, KeptValue kept) {
		resultsOf(plan.readOf(kept.key()), alias, rounds).keep(kept.rounds(), kept.result());
	}

	synchronized void keepFromStart(Map<DataKey, KeptResult> results) {
		results.forEach((key, result) -> run.resultsOf(plan.readOf(key)).keep(List.of(), result));
	}

	synchronized void keep(String alias, List<Integer> rounds, Map<DataKey, KeptResult> results) {
		keepAt(alias, rounds, rounds, results);
	}

	/** The number of a request is 1 more level after the rounds. */
	synchronized void keepOfARequest(String alias, List<Integer> rounds, int request,
			Map<DataKey, KeptResult> results) {
		keepAt(alias, rounds, withTheRequest(rounds, request), results);
	}

	private void keepAt(String alias, List<Integer> rounds, List<Integer> levels, Map<DataKey, KeptResult> results) {
		if (closed) {
			return;
		}
		// The round of the node can have ended in the meantime. The error must come before the first result is kept.
		roundOf(alias, rounds);
		results.forEach((key, result) -> {
			NodeRead read = plan.readOf(key);
			resultsOf(read, alias, levels).keep(selectedRounds(read, levels), result);
		});
	}

	/** Each result that the run keeps from the node in its current rounds. */
	synchronized List<KeptValue> keptOf(String alias, List<Integer> rounds) {
		if (closed) {
			return List.of();
		}
		List<KeptValue> kept = new ArrayList<>();
		Stream.of(plan.resultsOfNode(alias), plan.resultsOfARequest(alias), plan.resultsOfScript(alias))
			.flatMap(references -> references.keySet().stream())
			.forEach(key -> {
				NodeRead read = plan.readOf(key);
				resultsOf(read, alias, rounds).keptAt(selectedRounds(read, rounds))
					.forEach((selected, result) -> kept
						.add(new KeptValue(key, read.commonLoops(), selected, result)));
			});
		return kept;
	}

	/** The results that the run keeps from 1 request of a divided list, before the node gives their number. */
	synchronized List<KeptValue> keptOfARequest(String alias, List<Integer> rounds, int request) {
		if (closed) {
			return List.of();
		}
		List<Integer> levels = withTheRequest(rounds, request);
		List<KeptValue> kept = new ArrayList<>();
		plan.resultsOfARequest(alias).keySet().forEach(key -> {
			NodeRead read = plan.readOf(key);
			List<Integer> selected = selectedRounds(read, levels);
			KeptResult result = resultsOf(read, alias, levels).at(selected);
			if (result != null) {
				kept.add(new KeptValue(key, read.commonLoops(), selected, result));
			}
		});
		return kept;
	}

	/** The form in which {@link #restore} takes them, for results that the run does not keep. */
	synchronized List<KeptValue> asKept(String alias, List<Integer> rounds, Map<DataKey, KeptResult> results) {
		List<KeptValue> kept = new ArrayList<>(results.size());
		results.forEach((key, result) -> {
			NodeRead read = plan.readOf(key);
			kept.add(new KeptValue(key, read.commonLoops(), selectedRounds(read, rounds), result));
		});
		return kept;
	}

	/** Empty after the close, as the start of the LOOP then keeps no element. */
	synchronized Optional<List<PathValue>> elementsOfTheList(String loop, List<Integer> rounds) {
		return closed ? Optional.empty() : Optional.of(roundOf(loop, rounds).elementsOf(loop));
	}

	synchronized KeptResult read(String reader, List<Integer> rounds, WorkflowReference reference) {
		checkOpen(reader, rounds);
		if (!plan.names(reader, reference)) {
			throw new IllegalStateException("The start of the run did not name this reference for the node.");
		}
		return switch (reference) {
			case NodeData _, ScriptResult _, StartData _, GlobalParam _ ->
				select(plan.keptKeyOf(reader, reference), reader, rounds);
			case RoundElement element -> new Single(elementOf(element.alias(), reader, rounds));
			case RoundNumber number -> new Single(new PathValue.Found(plan.roundOf(number.alias(), reader, rounds)));
		};
	}

	/** Only for a reference whose values the plan keeps element by element. */
	synchronized KeptResult readElements(String reader, List<Integer> rounds, WorkflowReference reference) {
		checkOpen(reader, rounds);
		return select(plan.elementKeyOf(reader, reference), reader, rounds);
	}

	private KeptResult select(DataKey key, String reader, List<Integer> rounds) {
		return resultsOf(plan.readOf(key), reader, rounds).select(loop -> plan.roundOf(loop, reader, rounds));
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

	private static List<Integer> withTheRequest(List<Integer> rounds, int request) {
		List<Integer> levels = new ArrayList<>(rounds);
		levels.add(request);
		return levels;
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
