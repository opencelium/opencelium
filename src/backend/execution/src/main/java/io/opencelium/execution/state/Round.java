package io.opencelium.execution.state;

/// 1 round of 1 LOOP. A list of rounds goes from the outermost LOOP to the innermost one.
public record Round(String loop, int number) {
}
