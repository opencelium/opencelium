package io.opencelium.execution.data;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.execution.path.PathValue;
import io.opencelium.execution.path.PathValue.JsonText;

/** Not safe for 2 threads: {@link KeptValues} holds the lock. */
final class OpenRound {

	private final Set<String> endedReaders = new HashSet<>();

	private final Map<String, OpenLoop> loops = new HashMap<>();

	private final Map<DataKey, SelectedResults> results = new HashMap<>();

	void endReads(String reader) {
		if (!endedReaders.add(reader)) {
			throw new IllegalStateException("A node ends 1 time in its rounds, and the engine wrote a second end.");
		}
	}

	void checkOpen(String reader) {
		if (endedReaders.contains(reader)) {
			throw new IllegalStateException("The reads of this node have ended.");
		}
	}

	void startLoop(String loop, List<PathValue> elements) {
		loops.put(loop, new OpenLoop(elements));
	}

	void endLoop(String loop) {
		loop(loop).deleteRounds();
		loops.remove(loop);
	}

	void delete() {
		results.values().forEach(SelectedResults::delete);
		results.clear();
		loops.values().forEach(OpenLoop::deleteRounds);
		loops.clear();
	}

	OpenRound roundOf(String loop, int number) {
		return loop(loop).round(number);
	}

	void endRound(String loop, int number) {
		loop(loop).endRound(number);
	}

	PathValue elementOf(String loop, int number) {
		return loop(loop).element(number);
	}

	/** Only before the end of the first round, which deletes its element. */
	List<PathValue> elementsOf(String loop) {
		return List.copyOf(loop(loop).elements);
	}

	private OpenLoop loop(String alias) {
		OpenLoop loop = loops.get(alias);
		if (loop == null) {
			throw new IllegalStateException("The LOOP has not started, or it has ended.");
		}
		return loop;
	}

	SelectedResults resultsOf(NodeRead read) {
		return results.computeIfAbsent(read.key(), _ -> new SelectedResults(read));
	}

	void addTextsTo(Set<String> texts) {
		results.values().forEach(ofRead -> ofRead.addTextsTo(texts));
		loops.values().forEach(loop -> loop.addTextsTo(texts));
	}

	private static final class OpenLoop {

		private final List<PathValue> elements;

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
