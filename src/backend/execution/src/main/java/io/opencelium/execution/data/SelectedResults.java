package io.opencelium.execution.data;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToIntFunction;
import java.util.stream.IntStream;

import io.opencelium.execution.data.KeptResult.DefinitePart;
import io.opencelium.execution.data.KeptResult.EachRound;
import io.opencelium.execution.data.KeptResult.None;
import io.opencelium.execution.data.KeptResult.Single;
import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.path.KeptBody;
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

	private int openEnds;

	private Map<List<Integer>, Integer> numbersOfRounds = new HashMap<>();

	private Map<List<Integer>, KeptResult> results = new HashMap<>();

	SelectedResults(NodeRead read) {
		this.selectors = read.rounds();
		this.openEnds = read.ends();
	}

	void endReads() {
		if (--openEnds == 0) {
			numbersOfRounds = Map.of();
			delete();
		}
	}

	void delete() {
		results.values().forEach(result -> {
			if (result instanceof DefinitePart(_, KeptBody body)) {
				body.close();
			}
		});
		results = Map.of();
	}

	boolean areRead(List<Integer> rounds) {
		return openEnds > 0
				&& IntStream.range(0, rounds.size()).allMatch(i -> isSelected(rounds.get(i), rounds.subList(0, i)));
	}

	private boolean isSelected(int round, List<Integer> around) {
		return !(selectors.get(around.size()) instanceof FixedRound(int number))
				|| round == (number == LAST_ROUND ? numbersOfRounds.get(around) - 1 : number);
	}

	void startLoop(List<Integer> around, int numberOfRounds) {
		if (areRead(around)) {
			numbersOfRounds.put(around, numberOfRounds);
		}
	}

	void keep(List<Integer> rounds, KeptResult result) {
		if (areRead(rounds)) {
			results.put(rounds, result);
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

	void addTextsTo(Set<String> texts) {
		results.values().forEach(result -> {
			switch (result) {
				case Single(JsonText(String text)) -> texts.add(text);
				case DefinitePart(JsonText(String text), _) -> texts.add(text);
				default -> {
				}
			}
		});
	}

}
