package io.opencelium.core.dispatch.shared;

/**
 * The sequence in which the parts of the runs stop at the end of the Spring context. Spring stops a higher phase first. All
 * phases are below the one of the web server, so no request comes during these stops.
 * <ol>
 * <li>The queue gives no new turn, and the runs in their turn get to the engine or fail.</li>
 * <li>The engine ends its open runs, and the run records get their last states.</li>
 * <li>The watch ends. Until then, each open run gets its states and its signs of life.</li>
 * </ol>
 */
public final class RunLifecyclePhases {

	public static final int WATCH = 0;

	public static final int ENGINE = WATCH + 1;

	public static final int QUEUE = ENGINE + 1;

	private RunLifecyclePhases() {
	}

}
