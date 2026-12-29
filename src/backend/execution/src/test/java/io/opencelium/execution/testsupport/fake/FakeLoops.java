package io.opencelium.execution.testsupport.fake;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

import io.opencelium.execution.engine.flow.LoopExecution;
import io.opencelium.execution.engine.flow.LoopStart;
import io.opencelium.execution.testsupport.fixture.StopPoint;

public final class FakeLoops implements LoopExecution {

	private final Map<String, Supplier<LoopStart>> starts = new HashMap<>();

	private final Set<String> scripts = new HashSet<>();

	private final List<String> calls = new CopyOnWriteArrayList<>();

	public FakeLoops with(String alias, int rounds) {
		return with(alias, rounds, 1);
	}

	public FakeLoops with(String alias, int rounds, int concurrency) {
		return with(alias, () -> new LoopStart.Rounds(rounds, concurrency));
	}

	public FakeLoops with(String alias, Supplier<LoopStart> start) {
		starts.put(alias, start);
		return this;
	}

	public FakeLoops withAScript(String alias) {
		scripts.add(alias);
		return this;
	}

	public StopPoint hold(String alias, Supplier<LoopStart> start) {
		StopPoint open = new StopPoint();
		with(alias, () -> {
			open.run();
			return start.get();
		});
		return open;
	}

	/// For example `start loop_2 [1]`, `round-ended loop_2 [1, 0]` and `ended loop_2 [1]`.
	public List<String> calls() {
		return List.copyOf(calls);
	}

	@Override
	public boolean runsAScript(String loop) {
		return scripts.contains(loop);
	}

	@Override
	public LoopStart start(String loop, List<Integer> rounds) {
		calls.add("start " + loop + " " + rounds);
		return starts.getOrDefault(loop, () -> {
			throw new AssertionError("The test gives the LOOP " + loop + " no list.");
		}).get();
	}

	@Override
	public void roundEnded(String loop, List<Integer> rounds) {
		calls.add("round-ended " + loop + " " + rounds);
	}

	@Override
	public void ended(String loop, List<Integer> rounds) {
		calls.add("ended " + loop + " " + rounds);
	}

}
