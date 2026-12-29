package io.opencelium.core.setup.files;

import java.util.Optional;

public interface PlannedAction {

	String description();

	/**
	 * Fails only with a {@link SetupActionException}, without the text of the MongoDB driver, which can quote the
	 * connection string. After another exception, except a cancel, the plan undoes no action and puts back no file.
	 */
	void run();

	/**
	 * Runs also after a {@link #run()} that failed half-way, and while the files of the plan are still in place. The
	 * result says what the user must remove by hand.
	 */
	Optional<String> undo();

}
