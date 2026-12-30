package io.opencelium.core.dispatch;

import org.springframework.modulith.NamedInterface;

/// A start here examines no sender, so a request of an OpenCelium user must never come here.
@NamedInterface(name = "triggers", propagate = false)
public interface RunStartsForTriggers {

	ScheduledStartResult start(ScheduledStart start);

}
