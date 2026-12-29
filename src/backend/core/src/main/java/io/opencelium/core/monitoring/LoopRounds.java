package io.opencelium.core.monitoring;

public record LoopRounds(long total, long ended) {

	static final LoopRounds NONE = new LoopRounds(0, 0);

	LoopRounds withMore(int number) {
		return new LoopRounds(total + number, ended);
	}

	LoopRounds withAnEnd() {
		return new LoopRounds(total, ended + 1);
	}

}
