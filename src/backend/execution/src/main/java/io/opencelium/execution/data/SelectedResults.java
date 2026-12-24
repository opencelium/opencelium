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

/**
 * The results of a node, or the 1 result from the data of the start, for 1 {@link NodeRead}, in 1 round of the common
 * LOOPs. It keeps the result of each round that the selectors of the reference can select, until the last reader ends. It
 * also keeps the number of rounds of each LOOP that has a selector, because a reader after the LOOP must know the last
 * round.
 * <p>
 * The rounds in each method are the ones of the LOOPs with a selector, from the outer LOOP to the inner LOOP. They are
 * empty for a node without such a LOOP. The object that holds it has the lock.
 */
final class SelectedResults {

	/** The number in a selector that is the last round. Each other negative number is no round. */
	private static final int LAST_ROUND = -1;

	private static final KeptResult NOT_EXECUTED = new None(MissingReason.NOT_EXECUTED);

	private static final KeptResult NO_ROUND = new None(MissingReason.NO_ROUND);

	private final List<RoundSelector> selectors;

	/** The number of nodes and LOOPs whose reads have not ended. */
	private int openEnds;

	/** The number of rounds of each LOOP that executed, by the rounds around that LOOP. */
	private Map<List<Integer>, Integer> numbersOfRounds = new HashMap<>();

	private Map<List<Integer>, KeptResult> results = new HashMap<>();

	SelectedResults(NodeRead read) {
		this.selectors = read.rounds();
		this.openEnds = read.ends();
	}

	/** Ends the reads that end with 1 node or with 1 LOOP. The last one deletes the results. */
	void endReads() {
		if (--openEnds == 0) {
			numbersOfRounds = Map.of();
			delete();
		}
	}

	/** Deletes the results, and gives the memory of their evaluations back. */
	void delete() {
		results.values().forEach(result -> {
			if (result instanceof DefinitePart(_, KeptBody body)) {
				body.close();
			}
		});
		results = Map.of();
	}

	/**
	 * @param rounds the rounds of the node, or the rounds around a LOOP
	 * @return {@code true} when a node can still read a result of these rounds
	 */
	boolean areRead(List<Integer> rounds) {
		return openEnds > 0
				&& IntStream.range(0, rounds.size()).allMatch(i -> isSelected(rounds.get(i), rounds.subList(0, i)));
	}

	private boolean isSelected(int round, List<Integer> around) {
		return !(selectors.get(around.size()) instanceof FixedRound(int number))
				|| round == (number == LAST_ROUND ? numbersOfRounds.get(around) - 1 : number);
	}

	/** Keeps the number of rounds of a LOOP that starts. */
	void startLoop(List<Integer> around, int numberOfRounds) {
		if (areRead(around)) {
			numbersOfRounds.put(around, numberOfRounds);
		}
	}

	/** Keeps the result of the node, but no result that no node can read. */
	void keep(List<Integer> rounds, KeptResult result) {
		if (areRead(rounds)) {
			results.put(rounds, result);
		}
	}

	/**
	 * @param roundOf gives the number of the current round of a LOOP around the reader, by the alias of the LOOP
	 * @return the result of the round that the selectors name, or the results of each round
	 */
	KeptResult select(ToIntFunction<String> roundOf) {
		return select(List.of(), roundOf);
	}

	/** @param rounds the rounds that the first selectors selected; the next selector is for a LOOP in these rounds */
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

	/** Adds each JSON text of the results to the set. */
	void addTextsTo(Set<String> texts) {
		results.values().forEach(result -> {
			switch (result) {
				case Single(JsonText(String text)) -> texts.add(text);
				case DefinitePart(JsonText(String text), _) -> texts.add(text);
				default -> {
					// The result has no text.
				}
			}
		});
	}

}
