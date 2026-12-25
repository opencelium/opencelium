package io.opencelium.common.transport;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.common.workflow.OrderEntry;

/**
 * The data that core gives the engine for 1 run, 1 time, at the start of the run. The engine asks core for nothing after
 * it, so a later change of the workflow or of a setting changes no open run.
 *
 * @param run         the run ID, the same as in the {@link JobMessageStart} of the bytes
 * @param tenant      the tenant of the workflow
 * @param startedBy   the kind of the sender, as the run record has it, for example {@code user}; never the name of a person
 * @param startBefore the latest start time: at this time and after it, no engine starts the run
 * @param nodes       the JSON object of each node, by its alias, as the workflow holds it. A value in it is a {@link Map},
 *                    a {@link List}, a {@link String}, a {@link Number}, a {@link Boolean} or {@code null}
 * @param order       the order of the workflow
 * @param settings    the applied settings of the workflow
 * @param limits      the limits of the run
 */
public record JobMessage(String run, TenantId tenant, String startedBy, Instant startBefore, Map<String, Object> nodes,
		List<OrderEntry> order, RunSettings settings, RunLimits limits) {

	/** The copy of the nodes keeps their order. */
	public JobMessage {
		Objects.requireNonNull(run, "run");
		Objects.requireNonNull(tenant, "tenant");
		Objects.requireNonNull(startedBy, "startedBy");
		Objects.requireNonNull(startBefore, "startBefore");
		Objects.requireNonNull(settings, "settings");
		Objects.requireNonNull(limits, "limits");
		nodes = Collections.unmodifiableMap(new LinkedHashMap<>(nodes));
		order = List.copyOf(order);
	}

	/** Only the number of nodes: a value of a node can be a credential, and a log line can show the text of a record. */
	@Override
	public String toString() {
		return "JobMessage[run=" + run + ", tenant=" + tenant + ", startBefore=" + startBefore + ", nodes="
				+ nodes.size() + "]";
	}

}
