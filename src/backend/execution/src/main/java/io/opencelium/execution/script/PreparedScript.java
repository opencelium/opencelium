package io.opencelium.execution.script;

/**
 * A script after its preparation. Only the {@link RunScriptEngine} that made it can run it, and it can run it again and
 * again. It never comes from outside the engine.
 * <p>
 * The code can hold data of an OpenCelium user, so an implementation shows no part of it in its text form.
 */
public interface PreparedScript {

	long sizeInBytes();

}
