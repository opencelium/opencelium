package io.opencelium.core.connector.runs;

/**
 * Counts the data of a connector in a {@link RunGathering} for a test of another feature, where {@link RunConnectors} is a
 * mock. Only this package can count, so that no other feature takes from the limit of the connectors.
 */
public final class RunGatheringFixture {

	private RunGatheringFixture() {
	}

	/** The result of {@link RunConnectors} for a connector that the run can use: its data only while it is in the limit. */
	public static RunConnector countedResultOf(RunGathering run, RunConnector.Usable connector) {
		return run.takes(connector) ? connector : new RunConnector.AboveLimit();
	}

}
