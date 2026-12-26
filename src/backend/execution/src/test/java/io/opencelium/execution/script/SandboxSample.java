package io.opencelium.execution.script;

import io.roastedroot.quickjs4j.core.Engine;

/**
 * Breaks the rule "QuickJS4J and Endive only in execution.script.quickjs": a sandbox next to the contract of the script
 * engine. It is in this package and not with the other samples, because the rule must also hold here.
 */
class SandboxSample {

	int compile(String code) {
		try (Engine engine = Engine.builder().build()) {
			return engine.compile(code);
		}
	}

}
