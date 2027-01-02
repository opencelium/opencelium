package io.opencelium.core.dispatch.queue;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import io.opencelium.core.dispatch.shared.RunLimitSettings;
import io.opencelium.core.monitoring.WaitReason;
import io.opencelium.core.settings.SettingReader;

@Component
public final class RunPlaces implements Places {

	private final SettingReader settings;

	private final Set<String> open = new HashSet<>();

	RunPlaces(SettingReader settings) {
		this.settings = settings;
	}

	@Override
	public boolean isOneFree() {
		int places = readTheNumber();
		synchronized (this) {
			return open.size() < places;
		}
	}

	@Override
	public boolean take(String run) {
		int places = readTheNumber();
		synchronized (this) {
			return open.size() < places && open.add(run);
		}
	}

	/** A run that continues gets its place also above the number: it is open already. */
	public synchronized void takeForASavedRun(String run) {
		open.add(run);
	}

	/** No caller holds the lock during this read: the end of a run must not wait for the database. */
	private int readTheNumber() {
		return settings.integer(RunLimitSettings.MAX_PARALLEL);
	}

	@Override
	public synchronized void giveBack(String run) {
		open.remove(run);
	}

	@Override
	public Optional<WaitReason> waitReason() {
		return Optional.empty();
	}

}
