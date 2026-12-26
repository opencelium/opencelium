package io.opencelium.core.dispatch;

/**
 * No place for a start of a workflow got free in the time that a start can wait. Core did not read the workflow and kept
 * no run record, so the same request can succeed later.
 */
public final class StartsBusyException extends RuntimeException {

	public StartsBusyException() {
		super("No place for a start of a workflow got free in time.");
	}

}
