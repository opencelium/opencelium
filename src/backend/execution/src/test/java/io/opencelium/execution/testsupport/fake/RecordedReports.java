package io.opencelium.execution.testsupport.fake;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import io.opencelium.common.transport.CurrentRounds;
import io.opencelium.common.transport.NodeEndReport;
import io.opencelium.common.transport.RequestCounts;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunReports;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Records the reports of the engine. A report of a run can come on another thread than the one of the test. A test can let
 * the report of a start fail, as in an application without sufficient memory for it. The 2 branches of a Parallel can
 * report at the same time.
 */
public final class RecordedReports implements RunReports {

	private final List<String> refused = new ArrayList<>();

	private final List<String> steps = new CopyOnWriteArrayList<>();

	private final List<String> times = new CopyOnWriteArrayList<>();

	private final List<NodeEndReport> nodeEnds = new CopyOnWriteArrayList<>();

	private final Set<String> runsOfTheSteps = ConcurrentHashMap.newKeySet();

	private final List<RunEndReport> ended = new CopyOnWriteArrayList<>();

	private final Map<String, Runnable> atTheStartOfNodes = new ConcurrentHashMap<>();

	private volatile Error faultAtTheStart;

	/** @param fault the fault of the JVM that each report of the start of a run throws from now on; no list has this start */
	public void failAtTheStartOfARun(Error fault) {
		faultAtTheStart = fault;
	}

	/**
	 * @param work what the report of the start of the node does before the record of it, on the thread of the node. It can
	 *             throw a fault of the JVM, and then no list has this start.
	 */
	public void atTheStartOfTheNode(String alias, Runnable work) {
		atTheStartOfNodes.put(alias, work);
	}

	@Override
	public void jobMessageRefused(String run) {
		refused.add(run);
	}

	@Override
	public void runStarted(String run, List<String> nodes) {
		if (faultAtTheStart != null) {
			throw faultAtTheStart;
		}
		addStep(run, "run-started " + String.join(" ", nodes));
	}

	@Override
	public void runStarted(String run, List<String> nodes, Instant at) {
		runStarted(run, nodes);
		times.add("run-started " + at);
	}

	@Override
	public void nodeStarted(String run, String alias, CurrentRounds rounds) {
		atTheStartOfNodes.getOrDefault(alias, () -> {
		}).run();
		addStep(run, "node-started " + alias + placeOf(rounds));
	}

	@Override
	public void nodeStarted(String run, String alias, CurrentRounds rounds, Instant at) {
		nodeStarted(run, alias, rounds);
		times.add("node-started " + alias + placeOf(rounds) + " " + at);
	}

	@Override
	public void loopHasRounds(String run, String loop, CurrentRounds rounds, int number) {
		addStep(run, "loop-has-rounds " + loop + " " + number + placeOf(rounds));
	}

	@Override
	public void roundEnded(String run, String loop, CurrentRounds rounds) {
		addStep(run, "round-ended " + loop + placeOf(rounds));
	}

	@Override
	public void nodeEnded(NodeEndReport end) {
		nodeEnds.add(end);
		addStep(end.run(), "node-ended " + end.alias() + " " + end.state().name().toLowerCase(Locale.ROOT) + " "
				+ end.statusCode()
				+ (end.branch() == null ? "" : " " + end.branch().name().toLowerCase(Locale.ROOT))
				+ (end.requests() == null ? "" : " " + textOf(end.requests())) + placeOf(end.rounds()));
	}

	@Override
	public void nodeEnded(NodeEndReport end, Instant at) {
		nodeEnded(end);
		times.add("node-ended " + end.alias() + placeOf(end.rounds()) + " " + at);
	}

	private static String textOf(RequestCounts requests) {
		return "requests " + requests.total() + " " + requests.done() + " " + requests.failed();
	}

	private static String placeOf(CurrentRounds rounds) {
		return rounds.equals(CurrentRounds.NONE) ? "" : " " + rounds.outermostLoop() + rounds.numbers();
	}

	@Override
	public void runEnded(RunEndReport end) {
		ended.add(end);
	}

	private void addStep(String run, String step) {
		runsOfTheSteps.add(run);
		steps.add(step);
	}

	/** @return the run ID of each refused job message, in the order of the reports */
	public List<String> refused() {
		return List.copyOf(refused);
	}

	/**
	 * For example {@code node-ended if_1 done null then} and {@code node-ended createCI_1 failed null requests 3 2 1
	 * loop_1[2, 0]}: the numbers of all, of the correct and of the failed requests of a divided list, the outermost LOOP
	 * and the current rounds.
	 */
	public List<String> steps() {
		return List.copyOf(steps);
	}

	/** For example {@code node-ended createCI_1 2030-01-02T02:00:00Z}. */
	public List<String> times() {
		return List.copyOf(times);
	}

	/** The end of the only execution of the node. */
	public NodeEndReport endOf(String alias) {
		List<NodeEndReport> ends = nodeEnds.stream().filter(end -> end.alias().equals(alias)).toList();
		assertEquals(1, ends.size(), "the reports of the end of " + alias);
		return ends.getFirst();
	}

	/** @return the run ID of each run that a line of {@link #steps()} is about */
	public Set<String> runsOfTheSteps() {
		return Set.copyOf(runsOfTheSteps);
	}

	/** @return the end of each run until now, in the order of the reports */
	public List<RunEndReport> ended() {
		return List.copyOf(ended);
	}

}
