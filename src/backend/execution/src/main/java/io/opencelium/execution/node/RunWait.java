package io.opencelium.execution.node;

import java.time.Duration;

public interface RunWait {

	/// `false` when the run ends: then no next try starts.
	boolean beforeTheNextTry(Duration length);

}
