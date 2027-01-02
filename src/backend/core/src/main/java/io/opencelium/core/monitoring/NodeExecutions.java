package io.opencelium.core.monitoring;

public record NodeExecutions(long running, long done, long failed, long stopped) {

	public static final NodeExecutions NONE = new NodeExecutions(0, 0, 0, 0);

	NodeExecutions withAStart() {
		return new NodeExecutions(running + 1, done, failed, stopped);
	}

	NodeExecutions withAnEnd(NodeState state) {
		return switch (state) {
			case DONE -> new NodeExecutions(running - 1, done + 1, failed, stopped);
			case FAILED -> new NodeExecutions(running - 1, done, failed + 1, stopped);
			case STOPPED -> new NodeExecutions(running - 1, done, failed, stopped + 1);
			case NOT_STARTED, RUNNING ->
				throw new IllegalArgumentException("No execution ends with the state " + state.text() + ".");
		};
	}

	NodeExecutions afterTheRun() {
		return new NodeExecutions(0, done, failed + running, stopped);
	}

	NodeState lastState() {
		if (failed > 0) {
			return NodeState.FAILED;
		}
		return stopped > 0 ? NodeState.STOPPED : NodeState.DONE;
	}

}
