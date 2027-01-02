package io.opencelium.core.dispatch.queue;

import java.util.Optional;

import io.opencelium.core.monitoring.WaitReason;

/// The places for the open runs: the ones of this process, or the ones of the workers.
public interface Places {

	boolean isOneFree();

	boolean take(String run);

	void giveBack(String run);

	/// Empty also without a free place, when the run record must show no reason.
	Optional<WaitReason> waitReason();

}
