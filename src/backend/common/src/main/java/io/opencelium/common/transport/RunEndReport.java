package io.opencelium.common.transport;

import java.util.List;

/**
 * The end of 1 run.
 *
 * @param run    the run ID
 * @param state  the state after the end
 * @param errors the reasons of a failed run, 100 or less
 * @param nodes  the alias of each node of the workflow. A run that fails before its start has no other report, so this one
 *               names the nodes, and no node started.
 */
public record RunEndReport(String run, RunEndState state, List<ReportedError> errors, List<String> nodes) {

}
