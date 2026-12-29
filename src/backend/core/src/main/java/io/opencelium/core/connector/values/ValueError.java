package io.opencelium.core.connector.values;

/** 1 item that breaks a value rule. */
public record ValueError(String item, ValueProblem problem) {

}
