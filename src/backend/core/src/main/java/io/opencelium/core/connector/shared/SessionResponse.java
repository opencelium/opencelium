package io.opencelium.core.connector.shared;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(name = "ConnectorSession", description = "The connector session of a connector: the values of the step items"
		+ " that core keeps for its requests until the end of their lifetimes. Each field is in the body, also a field"
		+ " with null. The connector session holds no value.")
public record SessionResponse(
		@Schema(description = "The status of the connector session: active (the connector keeps at least 1 value of a"
				+ " step item whose lifetime has not ended) or none (no valid kept value: the connector never kept"
				+ " one, a value ended, a change removed it, or after the test the invoker changed or a global variable"
				+ " that the connector uses got a new value).") String status,
		@Schema(description = "The first end of a lifetime among the valid kept values in ISO 8601 and in UTC, for"
				+ " example 2026-12-16T09:30:00Z; null for the status none.") String expiresAt) {

	public static SessionResponse of(SessionState state) {
		return new SessionResponse(state.status().text(),
				state.expiresAt() == null ? null : state.expiresAt().toString());
	}

}
