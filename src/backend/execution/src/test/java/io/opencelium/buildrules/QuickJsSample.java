package io.opencelium.buildrules;

import io.roastedroot.quickjs4j.core.Engine;

/** Breaks the rule "QuickJS4J and Endive only in execution.script.quickjs": a second sandbox, without a limit. */
class QuickJsSample {

	int compile(String code) {
		try (Engine engine = Engine.builder().build()) {
			return engine.compile(code);
		}
	}

}
