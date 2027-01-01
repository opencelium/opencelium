package io.opencelium.core.dispatch.queue;

import java.util.HashSet;
import java.util.Set;

import org.springframework.stereotype.Component;

import io.opencelium.core.dispatch.shared.RunLimitSettings;
import io.opencelium.core.settings.SettingReader;

@Component
final class RunPlaces {

	private final SettingReader settings;

	private final Set<String> open = new HashSet<>();

	RunPlaces(SettingReader settings) {
		this.settings = settings;
	}

	boolean isOneFree() {
		int places = readTheNumber();
		synchronized (this) {
			return open.size() < places;
		}
	}

	boolean take(String run) {
		int places = readTheNumber();
		synchronized (this) {
			return open.size() < places && open.add(run);
		}
	}

	void takeForASavedRun(String run) {
		throw new UnsupportedOperationException();
	}

	/** No caller holds the lock during this read: the end of a run must not wait for the database. */
	private int readTheNumber() {
		return settings.integer(RunLimitSettings.MAX_PARALLEL);
	}

	synchronized void giveBack(String run) {
		open.remove(run);
	}

}
