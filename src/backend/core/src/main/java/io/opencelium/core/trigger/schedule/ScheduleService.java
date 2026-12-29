package io.opencelium.core.trigger.schedule;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.trigger.cron.CronRule;
import io.opencelium.core.workflow.WorkflowForTrigger;
import io.opencelium.core.workflow.WorkflowsForTriggers;

@Service
class ScheduleService {

	static final int PREVIEWED_TIMES = 5;

	private final WorkflowsForTriggers workflows;

	private final Clock clock;

	ScheduleService(WorkflowsForTriggers workflows, Clock clock) {
		this.workflows = workflows;
		this.clock = clock;
	}

	/// The access comes before the other fields: an error of a field must not show that the workflow exists.
	PreviewResult preview(UserPrincipal reader, Map<String, @Nullable Object> body) {
		PreviewFields fields = PreviewFields.examine(body);
		if (fields.workflow() == null) {
			return new PreviewResult.Invalid(fields.errors());
		}
		return workflows.find(reader, fields.workflow(), AccessLevel.VIEW)
			.map(workflow -> preview(workflow, fields))
			.orElseGet(PreviewResult.WorkflowNotFound::new);
	}

	private PreviewResult preview(WorkflowForTrigger workflow, PreviewFields fields) {
		Instant now = clock.instant();
		List<FieldError> errors = new ArrayList<>(fields.errors());
		Optional<CronRule> rule = Optional.ofNullable(fields.cron())
			.flatMap(cron -> CronRule.parse(cron, ZoneId.of(workflow.timeZone()), now));
		if (fields.cron() != null && rule.isEmpty()) {
			errors.add(new FieldError(PreviewFields.CRON, FieldProblem.WRONG_FORM));
		}
		return errors.isEmpty()
				? new PreviewResult.Previewed(workflow.timeZone(), rule.orElseThrow().nextTimes(now, PREVIEWED_TIMES))
				: new PreviewResult.Invalid(errors);
	}

}
