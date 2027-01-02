package io.opencelium.startup.setup.files;

import java.util.Optional;

public interface PlannedAction {

	String description();

	/**
	 * The setup prints the message of a {@link SetupActionException}, so it must not have the text of a
	 * database driver, which can quote the connection string. Of another exception, the setup prints only the class
	 * and the place.
	 */
	void run();

	/**
	 * Runs also after a {@link #run()} that failed half-way, and while the files of the plan are still in place. The
	 * result says what stays, and if the user must remove it or keep it.
	 */
	Optional<String> undo();

}
