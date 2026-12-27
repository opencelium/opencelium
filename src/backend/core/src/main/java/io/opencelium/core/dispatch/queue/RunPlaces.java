package io.opencelium.core.dispatch.queue;

import org.springframework.stereotype.Component;

import io.opencelium.core.settings.SettingReader;

/**
 * The places of this process for the open runs. A run uses 1 place from its turn to its end, also while the engine did not
 * start it yet. The setting {@code runs.max-parallel} gives the number of the places, and each call of {@link #take} reads
 * it, so a change applies without a restart. A smaller number takes no place away from an open run. More than 1 thread can
 * use the object.
 */
@Component
final class RunPlaces {

	private final SettingReader settings;

	RunPlaces(SettingReader settings) {
		this.settings = settings;
	}

	/**
	 * Takes a place for a run, before the run gets its turn.
	 *
	 * @param run the run ID
	 * @return {@code true} when the run got a place with this call; {@code false} when no place is free, or when the run has a
	 *         place already
	 */
	boolean take(String run) {
		throw new UnsupportedOperationException("The places of the open runs do not exist yet.");
	}

	/**
	 * Gives the place of a run back: at the end of the run, or when the run did not get its turn. Nothing changes for a run
	 * without a place, so a second call for the same run adds no place.
	 *
	 * @param run the run ID
	 */
	void giveBack(String run) {
		throw new UnsupportedOperationException("The places of the open runs do not exist yet.");
	}

}
