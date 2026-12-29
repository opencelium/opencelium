package io.opencelium.execution.script;

/**
 * Must show no code in its text form, which can hold user data. The branches of a run and the open rounds of a LOOP can run
 * 1 object together.
 */
public interface PreparedScript {

	long sizeInBytes();

}
