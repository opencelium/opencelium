package io.opencelium.common.transport;

import java.util.List;

/**
 * Takes the reports of an engine about the runs. The application that keeps the run records gives the implementation.
 * <p>
 * The branches of a Parallel execute at the same time, so 2 reports on nodes of 1 run can come at the same time on
 * different threads. The start of a run never comes at the same time as another report of this run. The same applies to the
 * end, with 1 exception: at the end of its process, the engine ends a run that still has an open request. A report on a node
 * can then come at the same time as the end or directly after it, and the application ignores such a report.
 */
public interface RunReports {

	/**
	 * The engine refused the job message of a run and does not start the run: it cannot open the bytes, their signature is
	 * incorrect, or it does not know their format number.
	 *
	 * @param run the run ID that the start of the bytes names. The signature did not prove it, so it can name another run
	 *            or no run.
	 */
	void jobMessageRefused(String run);

	/**
	 * The flow of a run started: the engine found no mistake in the workflow, and the first node comes next. The engine
	 * reports it 1 time, before each report on a node of the run. No report of a run waits for a write of the application
	 * or gives the engine an answer, and no report holds a value of the run.
	 *
	 * @param run   the run ID of a job message that the engine accepted
	 * @param nodes the alias of each node of the workflow, in the sequence of the workflow; no node started yet
	 */
	void runStarted(String run, List<String> nodes);

	/**
	 * A node started. The report comes before the first request of the node.
	 *
	 * @param run   the run ID of a run that started
	 * @param alias the alias of the node
	 */
	void nodeStarted(String run, String alias);

	/**
	 * A node ended. The report comes before the start of the next node in its list of the order.
	 *
	 * @param end the end of a node that started
	 */
	void nodeEnded(NodeEndReport end);

	/**
	 * A run ended. The engine reports the end of a run 1 time, and it sends no request of the run after it. The call can come
	 * on the thread of the run, which has no current tenant. At the end of the process of the engine, a node can still be
	 * open: it has no report of its end then.
	 *
	 * @param end the end of a run whose job message the engine could open. Each such run has this report, also when its flow
	 *            never started, for example because its latest start time was over.
	 */
	void runEnded(RunEndReport end);

}
