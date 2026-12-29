package io.opencelium.core.trigger.schedule;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.config.TerminalText;
import io.opencelium.core.trigger.cron.CronRule;
import io.opencelium.core.user.UsernameLookup;
import io.opencelium.core.workflow.WorkflowForTrigger;
import io.opencelium.core.workflow.WorkflowsForTriggers;

@Service
class ScheduleService {

	static final int PREVIEWED_TIMES = 5;

	private static final Log log = LogFactory.getLog(ScheduleService.class);

	private static final Comparator<ScheduleView> BY_NAMES = Comparator
		.comparing((ScheduleView schedule) -> schedule.workflow().name(), String.CASE_INSENSITIVE_ORDER)
		.thenComparing(ScheduleView::name, String.CASE_INSENSITIVE_ORDER)
		.thenComparing(ScheduleView::key);

	private static final int KEY_BYTES = 16;

	/// The next key must not be guessable from the last one, so that a key shows nothing about another make.
	private static final SecureRandom RANDOM = new SecureRandom();

	private static final Base64.Encoder KEY_FORM = Base64.getUrlEncoder().withoutPadding();

	private final ScheduleRepository schedules;

	private final WorkflowsForTriggers workflows;

	private final UsernameLookup users;

	private final Clock clock;

	ScheduleService(ScheduleRepository schedules, WorkflowsForTriggers workflows, UsernameLookup users, Clock clock) {
		this.schedules = schedules;
		this.workflows = workflows;
		this.users = users;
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
		Optional<CronRule> rule = ruleOf(fields.cron(), workflow, now, errors);
		return errors.isEmpty()
				? new PreviewResult.Previewed(workflow.timeZone(), rule.orElseThrow().nextTimes(now, PREVIEWED_TIMES))
				: new PreviewResult.Invalid(errors);
	}

	/// The access comes before the other fields, the same as for the preview.
	MakeResult make(UserPrincipal sender, Map<String, @Nullable Object> body) {
		ScheduleFields fields = ScheduleFields.examine(body);
		if (fields.workflow() == null) {
			return new MakeResult.Invalid(fields.errors());
		}
		return workflows.find(sender, fields.workflow(), AccessLevel.EDIT)
			.map(workflow -> make(sender, workflow, fields))
			.orElseGet(MakeResult.WorkflowNotFound::new);
	}

	private MakeResult make(UserPrincipal sender, WorkflowForTrigger workflow, ScheduleFields fields) {
		Instant now = clock.instant();
		List<FieldError> errors = new ArrayList<>(fields.errors());
		Optional<CronRule> rule = ruleOf(fields.cron(), workflow, now, errors);
		if (!errors.isEmpty()) {
			return new MakeResult.Invalid(errors);
		}
		Instant nextRunAt = fields.enabled() ? rule.orElseThrow().nextTimes(now, 1).getFirst() : null;
		return keep(sender, new ScheduleDocument(newKey(), sender.tenantId().value(), workflow.key(), fields.name(),
				fields.cron(), fields.enabled(), nextRunAt));
	}

	private MakeResult keep(UserPrincipal sender, ScheduleDocument schedule) {
		// Before the write: after it, a failed lookup would give an error for a schedule that exists.
		String username = printableUsernameOf(sender);
		// Again, directly before the write: the access can change after the first examination.
		Optional<WorkflowForTrigger> workflow = workflows.find(sender, schedule.workflowKey(), AccessLevel.EDIT);
		if (workflow.isEmpty()) {
			return new MakeResult.WorkflowNotFound();
		}
		schedules.insert(schedule);
		log.info("The OpenCelium user " + username + " made the schedule " + schedule.id() + " of the workflow "
				+ schedule.workflowKey() + ".");
		return new MakeResult.Made(ScheduleView.of(schedule, workflow.get()));
	}

	/// Empty for an unknown key and for no access to the workflow: the 2 cases must give the same response.
	Optional<ScheduleView> read(UserPrincipal reader, String key) {
		return schedules.findByKey(key)
			.flatMap(stored -> workflows.find(reader, stored.workflowKey(), AccessLevel.VIEW)
				.map(workflow -> ScheduleView.of(stored, workflow)));
	}

	List<ScheduleView> list(UserPrincipal reader) {
		return schedulesOf(workflows.findListed(reader));
	}

	List<ScheduleView> listAll(UserPrincipal reader) {
		return schedulesOf(workflows.findAll(reader));
	}

	/// Empty for an unknown workflow key and for no access: the 2 cases must give the same response.
	Optional<List<ScheduleView>> listOfWorkflow(UserPrincipal reader, String workflowKey) {
		return workflows.find(reader, workflowKey, AccessLevel.VIEW).map(workflow -> schedulesOf(List.of(workflow)));
	}

	private List<ScheduleView> schedulesOf(List<WorkflowForTrigger> readable) {
		// The database can give a workflow 2 times when its name changes during the read.
		Map<String, WorkflowForTrigger> byKey = readable.stream()
			.collect(Collectors.toMap(WorkflowForTrigger::key, Function.identity(), (_, later) -> later));
		return schedules.findByWorkflowKeys(byKey.keySet())
			.stream()
			.map(stored -> ScheduleView.of(stored, byKey.get(stored.workflowKey())))
			.sorted(BY_NAMES)
			.toList();
	}

	private static Optional<CronRule> ruleOf(@Nullable String cron, WorkflowForTrigger workflow, Instant now,
			List<FieldError> errors) {
		Optional<CronRule> rule = Optional.ofNullable(cron)
			.flatMap(text -> CronRule.parse(text, ZoneId.of(workflow.timeZone()), now));
		if (cron != null && rule.isEmpty()) {
			errors.add(new FieldError(FieldRules.CRON, FieldProblem.WRONG_FORM));
		}
		return rule;
	}

	/// A username can come from an IdP or a directory, so a control character in it must not forge another log line.
	private String printableUsernameOf(UserPrincipal user) {
		String userId = user.userId();
		return TerminalText.printable(users.usernamesOf(Set.of(userId)).getOrDefault(userId, userId));
	}

	private static String newKey() {
		byte[] bytes = new byte[KEY_BYTES];
		RANDOM.nextBytes(bytes);
		return KEY_FORM.encodeToString(bytes);
	}

}
