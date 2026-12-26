package io.opencelium.buildrules;

import run.endive.runtime.ByteArrayMemory;
import run.endive.wasm.types.MemoryLimits;

/** Breaks the rule "QuickJS4J and Endive only in execution.script.quickjs": the memory of a sandbox. */
class EndiveSample {

	ByteArrayMemory memory() {
		return new ByteArrayMemory(new MemoryLimits(1));
	}

}
