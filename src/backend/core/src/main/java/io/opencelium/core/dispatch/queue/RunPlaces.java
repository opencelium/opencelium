package io.opencelium.core.dispatch.queue;

import java.util.HashSet;
import java.util.Set;

import org.springframework.stereotype.Component;

import io.opencelium.core.dispatch.shared.RunLimitSettings;
import io.opencelium.core.settings.SettingReader;

/**
 * The places of this process for the open runs. A run uses 1 place from its turn to its end, also while the engine did not
 * start it yet. The setting {@value RunLimitSettings#MAX_PARALLEL} gives the number of the places, and each question for a
 * place reads it, so a change applies without a restart. A smaller number takes no place away from an open run. More than 1
 * thread can use the object.
 */
@Component
final class RunPlaces {

	private final SettingReader settings;

	/** The run ID of each run with a place. Guarded by this object. */
	private final Set<String> open = new HashSet<>();

	RunPlaces(SettingReader settings) {
		this.settings = settings;
	}

	/**
	 * Tells if a place is free at this moment, so that nobody looks for a run without one. Only {@link #take} gives a place.
	 *
	 * @throws IllegalStateException when the stored value of the setting is unreadable
	 */
	boolean isOneFree() {
		int places = readTheNumber();
		synchronized (this) {
			return open.size() < places;
		}
	}

	/**
	 * Takes a place for a run, before the run gets its turn.
	 *
	 * @param run the run ID
	 * @return {@code true} when the run got a place with this call; {@code false} when no place is free, or when the run has a
	 *         place already
	 * @throws IllegalStateException when the stored value of the setting is unreadable
	 */
	boolean take(String run) {
		int places = readTheNumber();
		synchronized (this) {
			return open.size() < places && open.add(run);
		}
	}

	/** No caller holds the lock during this read: the end of a run must not wait for a database that does not answer. */
	private int readTheNumber() {
		return settings.integer(RunLimitSettings.MAX_PARALLEL);
	}

	/**
	 * Gives the place of a run back: at the end of the run, or when the run did not get its turn. Nothing changes for a run
	 * without a place, so a second call for the same run adds no place.
	 *
	 * @param run the run ID
	 */
	synchronized void giveBack(String run) {
		open.remove(run);
	}

}
