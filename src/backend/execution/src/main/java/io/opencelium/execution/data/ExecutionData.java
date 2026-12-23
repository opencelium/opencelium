package io.opencelium.execution.data;

import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.path.ReceivedResponse;

/**
 * Keeps the results of the nodes of 1 run in memory, and gives a later node the value of each reference to them. The
 * engine makes it at the start of a run and writes the result of each node 1 time, when the node ends. A result does not
 * change after that. The values can be credentials, so no text form, no reason and no error message shows one.
 * <p>
 * The nodes of parallel branches end and ask at the same time on different threads, and the class is safe for that.
 */
public final class ExecutionData {

	/**
	 * @param evaluations evaluates the path of each reference
	 * @param limits      the limits of an evaluation for this run, from the start of the run
	 */
	public ExecutionData(EvaluationThreads evaluations, PathLimits limits) {
		throw new UnsupportedOperationException();
	}

	/**
	 * Keeps the response of a node that ended.
	 *
	 * @param alias    the alias of the node
	 * @param response the response that the node got
	 * @throws IllegalStateException when the node has a result: the engine wrote it 2 times. The first result stays.
	 */
	public void nodeEnded(String alias, ReceivedResponse response) {
		throw new UnsupportedOperationException();
	}

	/**
	 * Keeps the end of a node that sent its request and got no response, for example at a time limit.
	 *
	 * @param alias the alias of the node
	 * @throws IllegalStateException when the node has a result: the engine wrote it 2 times. The first result stays.
	 */
	public void nodeEndedWithoutResponse(String alias) {
		throw new UnsupportedOperationException();
	}

	/**
	 * @param reader the alias of the node with the references
	 * @return the values that this node reads
	 */
	public RunValues viewOf(String reader) {
		throw new UnsupportedOperationException();
	}

}
