package io.opencelium.common.transport;

import java.util.ArrayList;
import java.util.List;

import org.jspecify.annotations.Nullable;

/// The numbers go from the outermost LOOP to the innermost one, and the first round is 0.
public record CurrentRounds(@Nullable String outermostLoop, List<Integer> numbers) {

	/// For a node outside each LOOP.
	public static final CurrentRounds NONE = new CurrentRounds(null, List.of());

	public CurrentRounds {
		numbers = List.copyOf(numbers);
	}

	public CurrentRounds inRound(String loop, int number) {
		List<Integer> inner = new ArrayList<>(numbers);
		inner.add(number);
		return new CurrentRounds(outermostLoop == null ? loop : outermostLoop, inner);
	}

}
