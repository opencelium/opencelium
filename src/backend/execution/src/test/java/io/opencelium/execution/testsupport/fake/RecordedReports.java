package io.opencelium.execution.testsupport.fake;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import io.opencelium.common.transport.NodeEndReport;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunReports;

/**
 * Records the reports of the engine. A report of a run can come on another thread than the one of the test. A test can let
 * the report of a start fail, as in an application without sufficient memory for it. The 2 branches of a Parallel can
 * report at the same time.
 */
public final class RecordedReports implements RunReports {

	private final List<String> refused = new ArrayList<>();

	private final List<String> steps = new CopyOnWriteArrayList<>();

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
	public void nodeStarted(String run, String alias) {
		atTheStartOfNodes.getOrDefault(alias, () -> {
		}).run();
		addStep(run, "node-started " + alias);
	}

	@Override
	public void nodeEnded(NodeEndReport end) {
		addStep(end.run(), "node-ended " + end.alias() + " " + end.state().name().toLowerCase(Locale.ROOT) + " "
				+ end.statusCode()
				+ (end.branch() == null ? "" : " " + end.branch().name().toLowerCase(Locale.ROOT)));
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
	 * @return 1 line for each start of a run, start of a node and end of a node until now, in the order of the reports: for
	 *         example {@code run-started getTickets_1 createCI_1}, {@code node-started getTickets_1} and
	 *         {@code node-ended getTickets_1 done 200}. A node without a status code has the text {@code null} there. The end
	 *         of an IF also has the branch: {@code node-ended if_1 done null then}.
	 */
	public List<String> steps() {
		return List.copyOf(steps);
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
