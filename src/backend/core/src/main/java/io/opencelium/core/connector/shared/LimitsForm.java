package io.opencelium.core.connector.shared;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

import io.opencelium.common.connector.ConnectorLimits;

@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(name = "ConnectorLimits", description = "The limits of the requests of a connector: at least 1 of the 2"
		+ " fields. A change gives the full object, and null in a field is the same as no field. A read gives each"
		+ " field, with null for a limit that the connector does not have.")
public record LimitsForm(
		@Schema(description = "The largest number of open requests at the same time, or null for no such limit.",
				minimum = "" + ConnectorLimits.MIN_NUMBER, maximum = "" + ConnectorLimits.MAX_PARALLEL_REQUESTS)
		@Nullable Integer maxParallelRequests,
		@Schema(description = "The largest number of requests that go out in 1 period, or null for no such limit.")
		@Nullable PaceForm pace) {

	static @Nullable LimitsForm of(@Nullable ConnectorLimits limits) {
		if (limits == null) {
			return null;
		}
		ConnectorLimits.Pace pace = limits.pace();
		return new LimitsForm(limits.maxParallelRequests(),
				pace == null ? null : new PaceForm(pace.requests(), pace.seconds()));
	}

	@Schema(name = "ConnectorPace", description = "A number of requests in 1 period. It has both fields.")
	public record PaceForm(
			@Schema(description = "The number of requests that can go out in 1 period.",
					requiredMode = Schema.RequiredMode.REQUIRED, minimum = "" + ConnectorLimits.MIN_NUMBER,
					maximum = "" + ConnectorLimits.Pace.MAX_REQUESTS) int requests,
			@Schema(description = "The length of the period, in seconds.", requiredMode = Schema.RequiredMode.REQUIRED,
					minimum = "" + ConnectorLimits.MIN_NUMBER, maximum = "" + ConnectorLimits.Pace.MAX_SECONDS)
			int seconds) {

	}

}
