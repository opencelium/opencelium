package io.opencelium.common.transport;

/** Takes the reports of an engine about the runs. The application that keeps the run records gives the implementation. */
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
	 * A run ended. The engine reports the end of a run 1 time, and it sends no request of the run after it. The call can come
	 * on the thread of the run, which has no current tenant.
	 *
	 * @param end the end of a run whose job message the engine accepted
	 */
	void runEnded(RunEndReport end);

}
