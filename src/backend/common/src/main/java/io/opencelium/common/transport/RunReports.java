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

}
