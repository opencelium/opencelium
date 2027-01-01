package io.opencelium.execution.engine.flow;

import java.util.Arrays;
import java.util.List;

/// 1 node can execute in many rounds of its LOOPs. `rounds` goes from the outermost LOOP to the innermost one.
public record NodeInRounds(String alias, List<Integer> rounds) implements Comparable<NodeInRounds> {

	public NodeInRounds {
		rounds = List.copyOf(rounds);
	}

	/// A user can write many aliases with 1 hash code: only the order of the keys then keeps a map fast.
	@Override
	public int compareTo(NodeInRounds other) {
		int byAlias = alias.compareTo(other.alias);
		return byAlias != 0 ? byAlias : Arrays.compare(numbers(rounds), numbers(other.rounds));
	}

	private static int[] numbers(List<Integer> rounds) {
		return rounds.stream().mapToInt(Integer::intValue).toArray();
	}

}
