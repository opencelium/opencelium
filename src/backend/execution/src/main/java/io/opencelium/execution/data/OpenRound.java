package io.opencelium.execution.data;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.execution.path.PathValue;
import io.opencelium.execution.path.PathValue.JsonText;

/**
 * The state of 1 round of a LOOP from its start to its end, or of the run outside each LOOP. It holds which nodes ended,
 * the LOOPs that started in the round, and the results that only the nodes in the round read. The rounds of an inner LOOP
 * are in the round of the outer LOOP. So the end of a round deletes all of this in 1 step, and it changes no other round.
 * <p>
 * The object that holds it has the lock.
 */
final class OpenRound {

	/** The alias of each node in this round whose reads have ended. */
	private final Set<String> endedReaders = new HashSet<>();

	/** The LOOPs in this round that started and have not ended, by alias. */
	private final Map<String, OpenLoop> loops = new HashMap<>();

	private final Map<DataKey, SelectedResults> results = new HashMap<>();

	/** @throws IllegalStateException when the reads of the node have ended in this round */
	void endReads(String reader) {
		if (!endedReaders.add(reader)) {
			throw new IllegalStateException("A node ends 1 time in its rounds, and the engine wrote a second end.");
		}
	}

	/** @throws IllegalStateException when the reads of the node have ended in this round */
	void checkOpen(String reader) {
		if (endedReaders.contains(reader)) {
			throw new IllegalStateException("The reads of this node have ended.");
		}
	}

	/** @param elements the element of each round of the LOOP: a JSON text, or the limit that the text went above */
	void startLoop(String loop, List<PathValue> elements) {
		loops.put(loop, new OpenLoop(elements));
	}

	/** @throws IllegalStateException when the LOOP has no round now */
	void endLoop(String loop) {
		loop(loop).deleteRounds();
		loops.remove(loop);
	}

	/** Deletes the results and the LOOPs in this round, and gives the memory of their evaluations back. */
	void delete() {
		results.values().forEach(SelectedResults::delete);
		results.clear();
		loops.values().forEach(OpenLoop::deleteRounds);
		loops.clear();
	}

	/**
	 * @param loop   the alias of a LOOP in this round
	 * @param number the number of a round of the LOOP
	 * @return the round
	 * @throws IllegalStateException when the LOOP does not have the round now
	 */
	OpenRound roundOf(String loop, int number) {
		return loop(loop).round(number);
	}

	/** @throws IllegalStateException when the LOOP does not have the round now */
	void endRound(String loop, int number) {
		loop(loop).endRound(number);
	}

	/** @throws IllegalStateException when the LOOP does not have the round now */
	PathValue elementOf(String loop, int number) {
		return loop(loop).element(number);
	}

	private OpenLoop loop(String alias) {
		OpenLoop loop = loops.get(alias);
		if (loop == null) {
			throw new IllegalStateException("The LOOP has not started, or it has ended.");
		}
		return loop;
	}

	/** @return the results for the readers of which this is the round of the common LOOPs */
	SelectedResults resultsOf(NodeRead read) {
		return results.computeIfAbsent(read.key(), _ -> new SelectedResults(read));
	}

	/** Adds each JSON text in this round to the set, also of the rounds in it. */
	void addTextsTo(Set<String> texts) {
		results.values().forEach(ofRead -> ofRead.addTextsTo(texts));
		loops.values().forEach(loop -> loop.addTextsTo(texts));
	}

	/** The rounds of a LOOP that has started. */
	private static final class OpenLoop {

		/** The element of each round; {@code null} after the end of the round. */
		private final List<PathValue> elements;

		/** Each round in which a node did something, by its number. A LOOP can have very many rounds that wait. */
		private final Map<Integer, OpenRound> rounds = new HashMap<>();

		OpenLoop(List<PathValue> elements) {
			this.elements = new ArrayList<>(elements);
		}

		PathValue element(int number) {
			if (number < 0 || number >= elements.size() || elements.get(number) == null) {
				throw new IllegalStateException("The LOOP does not have this round, or the round has ended.");
			}
			return elements.get(number);
		}

		OpenRound round(int number) {
			element(number);
			return rounds.computeIfAbsent(number, _ -> new OpenRound());
		}

		void endRound(int number) {
			element(number);
			elements.set(number, null);
			OpenRound ended = rounds.remove(number);
			if (ended != null) {
				ended.delete();
			}
		}

		void deleteRounds() {
			rounds.values().forEach(OpenRound::delete);
		}

		void addTextsTo(Set<String> texts) {
			elements.forEach(element -> {
				if (element instanceof JsonText(String text)) {
					texts.add(text);
				}
			});
			rounds.values().forEach(round -> round.addTextsTo(texts));
		}

	}

}
