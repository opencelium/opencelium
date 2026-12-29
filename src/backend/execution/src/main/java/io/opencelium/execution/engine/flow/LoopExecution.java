package io.opencelium.execution.engine.flow;

import java.util.List;

public interface LoopExecution {

	/// `rounds` has only the LOOPs around this one, from the outermost to the innermost.
	LoopStart start(String loop, List<Integer> rounds);

	/// The last number of `rounds` is the round that ended. Only for a round that came to the end of its body.
	void roundEnded(String loop, List<Integer> rounds);

	/// Comes after the end of each round that started, also after a stop, but only when the start gave a number of
	/// rounds.
	void ended(String loop, List<Integer> rounds);

}
