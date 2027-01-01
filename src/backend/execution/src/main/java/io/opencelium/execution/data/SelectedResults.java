package io.opencelium.execution.data;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToIntFunction;
import java.util.stream.IntStream;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.data.KeptResult.DefinitePart;
import io.opencelium.execution.data.KeptResult.EachElement;
import io.opencelium.execution.data.KeptResult.EachRound;
import io.opencelium.execution.data.KeptResult.None;
import io.opencelium.execution.data.KeptResult.Single;
import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.path.KeptBody;
import io.opencelium.execution.path.PathValue;
import io.opencelium.execution.path.PathValue.JsonText;
import io.opencelium.execution.reference.RoundSelector;
import io.opencelium.execution.reference.RoundSelector.FixedRound;
import io.opencelium.execution.reference.RoundSelector.SameRound;

/** Not safe for 2 threads: {@link KeptValues} holds the lock. */
final class SelectedResults {

	private static final int LAST_ROUND = -1;

	private static final KeptResult NOT_EXECUTED = new None(MissingReason.NOT_EXECUTED);

	private static final KeptResult NO_ROUND = new None(MissingReason.NO_ROUND);

	private final List<RoundSelector> selectors;

	/** The last selector then selects a request of a divided list, and not a round. */
	private final boolean selectsARequest;

	private int openEnds;

	private Map<List<Integer>, Integer> numbersOfRounds = new HashMap<>();

	private Map<List<Integer>, KeptResult> results = new HashMap<>();

	SelectedResults(NodeRead read) {
		this.selectors = read.rounds();
		this.selectsARequest = read.key().selectsARequest();
		this.openEnds = read.ends();
	}

	void endReads() {
		if (--openEnds == 0) {
			numbersOfRounds = Map.of();
			delete();
		}
	}

	void delete() {
		results.values().forEach(SelectedResults::close);
		results = Map.of();
	}

	static void close(KeptResult result) {
		if (result instanceof DefinitePart(_, KeptBody body)) {
			body.close();
		}
	}

	boolean areRead(List<Integer> rounds) {
		return openEnds > 0
				&& IntStream.range(0, rounds.size()).allMatch(i -> isSelected(rounds.get(i), rounds.subList(0, i)));
	}

	private boolean isSelected(int round, List<Integer> around) {
		if (!(selectors.get(around.size()) instanceof FixedRound(int number))) {
			return true;
		}
		if (number != LAST_ROUND) {
			return round == number;
		}
		// Only the end of a node gives the number of its requests, so each request can be the last one until the next.
		return isTheRequest(around.size()) || round == numbersOfRounds.get(around) - 1;
	}

	private boolean isTheRequest(int level) {
		return selectsARequest && level == selectors.size() - 1;
	}

	void setNumber(List<Integer> around, int number) {
		if (areRead(around)) {
			numbersOfRounds.put(around, number);
		}
	}

	void keep(List<Integer> rounds, KeptResult result) {
		if (areRead(rounds)) {
			if (selectsARequest && selectors.getLast() instanceof FixedRound(int number) && number == LAST_ROUND) {
				deleteTheRequestBefore(rounds);
			}
			results.put(rounds, result);
		}
	}

	/** The result in these rounds, or 1 for each request that the node sent in them. */
	Map<List<Integer>, KeptResult> keptAt(List<Integer> rounds) {
		Map<List<Integer>, KeptResult> found = new LinkedHashMap<>();
		if (selectsARequest) {
			for (int request = 0; request < numbersOfRounds.getOrDefault(rounds, 0); request++) {
				addTo(found, inRound(rounds, request));
			}
		}
		else {
			addTo(found, rounds);
		}
		return found;
	}

	private void addTo(Map<List<Integer>, KeptResult> found, List<Integer> rounds) {
		KeptResult result = results.get(rounds);
		if (result != null) {
			found.put(rounds, result);
		}
	}

	private void deleteTheRequestBefore(List<Integer> rounds) {
		int request = rounds.getLast();
		if (request > 0) {
			close(results.remove(inRound(rounds.subList(0, rounds.size() - 1), request - 1)));
		}
	}

	KeptResult select(ToIntFunction<String> roundOf) {
		return select(List.of(), roundOf);
	}

	private KeptResult select(List<Integer> rounds, ToIntFunction<String> roundOf) {
		if (rounds.size() == selectors.size()) {
			return results.getOrDefault(rounds, NOT_EXECUTED);
		}
		Integer number = numbersOfRounds.get(rounds);
		if (number == null) {
			return NOT_EXECUTED;
		}
		return switch (selectors.get(rounds.size())) {
			case RoundSelector.EachRound _ -> new EachRound(IntStream.range(0, number)
				.mapToObj(round -> select(inRound(rounds, round), roundOf))
				.toList());
			case FixedRound(int round) -> selectOne(round == LAST_ROUND ? number - 1 : round, number, rounds, roundOf);
			case SameRound(String loop) -> selectOne(roundOf.applyAsInt(loop), number, rounds, roundOf);
		};
	}

	private KeptResult selectOne(int round, int numberOfRounds, List<Integer> around, ToIntFunction<String> roundOf) {
		return round >= 0 && round < numberOfRounds ? select(inRound(around, round), roundOf) : NO_ROUND;
	}

	private static List<Integer> inRound(List<Integer> around, int round) {
		List<Integer> rounds = new ArrayList<>(around);
		rounds.add(round);
		return rounds;
	}

	/** {@code null} when the run keeps none in these rounds. */
	@Nullable KeptResult at(List<Integer> rounds) {
		return results.get(rounds);
	}

	void addTextsTo(Set<String> texts) {
		results.values().forEach(result -> {
			switch (result) {
				case Single(JsonText(String text)) -> texts.add(text);
				case DefinitePart(JsonText(String text), _) -> texts.add(text);
				case EachElement(List<PathValue> values) -> values.forEach(value -> {
					if (value instanceof JsonText(String text)) {
						texts.add(text);
					}
				});
				default -> {
				}
			}
		});
	}

}
