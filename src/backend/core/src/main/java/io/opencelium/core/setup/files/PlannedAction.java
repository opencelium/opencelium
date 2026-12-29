package io.opencelium.core.setup.files;

import java.util.Optional;

/**
 * A side effect that the plan runs after its files are in place, for example the installation of the service. An
 * action prints its own progress, through the prompter of the step that planned it.
 */
public interface PlannedAction {

	/** One line for the summary, for example {@code Install the service opencelium}. */
	String description();

	/**
	 * Fails only with a {@link SetupActionException}, without the text of the MongoDB driver, which can quote the
	 * connection string. After another exception, except a cancel, the plan undoes no action and puts back no file.
	 */
	void run();

	/**
	 * Undoes what {@link #run()} made, also after a run that failed half-way. It runs while the files of the plan are
	 * still in place.
	 *
	 * @return what is left for the user to remove by hand; empty when nothing is left
	 */
	Optional<String> undo();

}
