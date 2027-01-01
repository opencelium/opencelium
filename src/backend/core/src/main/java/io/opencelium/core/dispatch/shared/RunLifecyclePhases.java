package io.opencelium.core.dispatch.shared;

/**
 * Spring stops a higher phase first, and the web server before all of these: the queue gives no new turn and no saved
 * run continues, then the engine stops its open runs. The watch ends last, because each open run needs its signs of
 * life until then.
 */
public final class RunLifecyclePhases {

	public static final int WATCH = 0;

	public static final int ENGINE = WATCH + 1;

	public static final int QUEUE = ENGINE + 1;

	private RunLifecyclePhases() {
	}

}
