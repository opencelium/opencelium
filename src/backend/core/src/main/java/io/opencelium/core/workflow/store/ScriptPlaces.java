package io.opencelium.core.workflow.store;

import java.util.Optional;
import java.util.function.Function;

import org.springframework.stereotype.Component;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.execution.script.ScriptEngine;

/** The places of the OpenCelium users at the script engine. */
@Component
class ScriptPlaces {

	/** @param scriptEngine the script engine of the installation; empty when it has none, as in the cloud mode */
	ScriptPlaces(Optional<ScriptEngine> scriptEngine) {
	}

	/** Runs the examination of 1 request with the script engine. */
	<T> T examine(UserPrincipal sender, Function<Optional<ScriptEngine>, T> examination) {
		throw new UnsupportedOperationException();
	}

	/** @return {@code true} when no request has a place or waits for one */
	boolean isEmpty() {
		throw new UnsupportedOperationException();
	}

}
