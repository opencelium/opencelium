package io.opencelium.core.monitoring;

import java.util.Optional;

/// Why a run without its turn waits at this moment. Empty when its run record must show no reason.
public interface WaitReasons {

	Optional<WaitReason> current();

}
