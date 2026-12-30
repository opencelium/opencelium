package io.opencelium.core.dispatch;

import org.springframework.modulith.NamedInterface;

import io.opencelium.execution.path.PathLimits;

@NamedInterface(name = "triggers", propagate = false)
public interface PathLimitsForTriggers {

	PathLimits read();

}
