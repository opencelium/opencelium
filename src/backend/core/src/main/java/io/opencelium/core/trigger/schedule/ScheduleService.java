package io.opencelium.core.trigger.schedule;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccessDeniedException;
import io.opencelium.core.config.TerminalText;
import io.opencelium.core.monitoring.RunService;
import io.opencelium.core.monitoring.RunsOfASchedule;
import io.opencelium.core.trigger.cron.CronRule;
import io.opencelium.core.user.UsernameLookup;
import io.opencelium.core.workflow.SchedulesOfWorkflows;
import io.opencelium.core.workflow.WorkflowForTrigger;
import io.opencelium.core.workflow.WorkflowsByKey;
import io.opencelium.core.workflow.WorkflowsForTriggers;

@Service
class ScheduleService implements SchedulesOfWorkflows {

	static final int PREVIEWED_TIMES = 5;

	private static final int MAX_WRITE_TRIES = 10;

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

	private final EarliestNextTimes earliestNextTimes;

	private final WorkflowsForTriggers workflows;

	private final RunService runs;

	private final UsernameLookup users;

	private final Clock clock;

	ScheduleService(ScheduleRepository schedules, EarliestNextTimes earliestNextTimes, WorkflowsForTriggers workflows,
			RunService runs, UsernameLookup users, Clock clock) {
		this.schedules = schedules;
		this.earliestNextTimes = earliestNextTimes;
		this.workflows = workflows;
		this.runs = runs;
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
				fields.cron(), fields.enabled(), nextRunAt, null));
	}

	private MakeResult keep(UserPrincipal sender, ScheduleDocument schedule) {
		String username = printableUsernameOf(sender);
		return keepAround(schedule.nextRunAt(), () -> insert(sender, username, schedule));
	}

	private MakeResult insert(UserPrincipal sender, String username, ScheduleDocument schedule) {
		// Again, directly before the write: the access can change after the first examination.
		Optional<WorkflowForTrigger> workflow = workflows.find(sender, schedule.workflowKey(), AccessLevel.EDIT);
		if (workflow.isEmpty()) {
			return new MakeResult.WorkflowNotFound();
		}
		schedules.insert(schedule);
		log.info("The OpenCelium user " + username + " made the schedule " + schedule.id() + " of the workflow "
				+ schedule.workflowKey() + ".");
		return new MakeResult.Made(
				new ScheduleWithRuns(ScheduleView.of(schedule, workflow.get()), RunsOfASchedule.NONE));
	}

	/// Empty for an unknown key and for no access to the workflow: the 2 cases must give the same response.
	Optional<ScheduleWithRuns> read(UserPrincipal reader, String key) {
		return find(reader, key, AccessLevel.VIEW).map(schedule -> withRuns(List.of(schedule)).getFirst());
	}

	private List<ScheduleWithRuns> withRuns(List<ScheduleView> readable) {
		Map<String, RunsOfASchedule> runsByKey = runs
			.findRunsOf(readable.stream().map(ScheduleView::key).collect(Collectors.toSet()));
		return readable.stream()
			.map(schedule -> new ScheduleWithRuns(schedule, runsByKey.get(schedule.key())))
			.toList();
	}

	/// A write asks before the errors of the fields, and again directly before each try of the write, because the
	/// access can change after the first examination.
	private Optional<ScheduleView> find(UserPrincipal user, String key, AccessLevel needed) {
		return schedules.findByKey(key)
			.flatMap(stored -> workflows.find(user, stored.workflowKey(), needed)
				.map(workflow -> ScheduleView.of(stored, workflow)));
	}

	/// The access comes before the fields, the same as for the make.
	ChangeResult change(UserPrincipal sender, String key, Map<String, @Nullable Object> body) {
		Optional<ScheduleView> stored = find(sender, key, AccessLevel.EDIT);
		if (stored.isEmpty()) {
			return new ChangeResult.NotFound();
		}
		ChangeFields fields = ChangeFields.examine(body);
		List<FieldError> errors = new ArrayList<>(fields.errors());
		ruleOf(fields.cron(), stored.get().workflow(), clock.instant(), errors);
		if (!errors.isEmpty()) {
			return new ChangeResult.Invalid(errors);
		}
		String username = printableUsernameOf(sender);
		// Before the write: after it, a failed read would give an error for a write that core did.
		RunsOfASchedule runsOfTheSchedule = runs.findRunsOf(Set.of(key)).get(key);
		Optional<ScheduleView> changed = write(() -> find(sender, key, AccessLevel.EDIT), key, fields);
		if (changed.isEmpty()) {
			return new ChangeResult.NotFound();
		}
		logWrite(username, "changed", List.of(changed.get()));
		return new ChangeResult.Changed(new ScheduleWithRuns(changed.get(), runsOfTheSchedule));
	}

	/// False for an unknown key and for no access to the workflow: the 2 cases must give the same response.
	boolean delete(UserPrincipal sender, String key) {
		if (find(sender, key, AccessLevel.EDIT).isEmpty()) {
			return false;
		}
		String username = printableUsernameOf(sender);
		Optional<ScheduleView> deleted = find(sender, key, AccessLevel.EDIT)
			.filter(found -> schedules.delete(found.key()));
		deleted.ifPresent(schedule -> logWrite(username, "deleted", List.of(schedule)));
		return deleted.isPresent();
	}

	ListWriteResult switchList(UserPrincipal sender, Map<String, @Nullable Object> body) {
		ScheduleKeys fields = ScheduleKeys.examineSwitch(body);
		ChangeFields change = ChangeFields.ofASwitch(fields.enabled());
		String done = Boolean.TRUE.equals(fields.enabled()) ? "switched on" : "switched off";
		return writeList(sender, fields, done,
				schedule -> write(() -> findOfAList(sender, schedule.key()), schedule.key(), change).isPresent());
	}

	/// The same as [#find] with `edit`, but the refusal of an access level that is too low names the schedule key.
	private Optional<ScheduleView> findOfAList(UserPrincipal sender, String key) {
		return examine(sender, List.of(key)).schedules().stream().findFirst();
	}

	ListWriteResult deleteList(UserPrincipal sender, Map<String, @Nullable Object> body) {
		return writeList(sender, ScheduleKeys.examineDelete(body), "deleted",
				schedule -> schedules.delete(schedule.key()));
	}

	/// `write` gives false when the schedule or the access to its workflow is gone in between, and the log line must not
	/// name such a schedule. When this request wrote nothing, it gets the answer for unknown keys.
	private ListWriteResult writeList(UserPrincipal sender, ScheduleKeys fields, String done,
			Predicate<ScheduleView> write) {
		if (fields.keys().isEmpty()) {
			return new ListWriteResult.Invalid(fields.errors());
		}
		Examined first = examine(sender, fields.keys());
		if (!first.notFound().isEmpty()) {
			return new ListWriteResult.NotFound(first.notFound());
		}
		if (!fields.errors().isEmpty()) {
			return new ListWriteResult.Invalid(fields.errors());
		}
		String username = printableUsernameOf(sender);
		// All schedules before the first write: a refusal of 1 must change nothing.
		Examined examined = examine(sender, fields.keys());
		if (!examined.notFound().isEmpty()) {
			return new ListWriteResult.NotFound(examined.notFound());
		}
		List<ScheduleView> written = new ArrayList<>();
		try {
			for (ScheduleView schedule : examined.schedules()) {
				if (write.test(schedule)) {
					written.add(schedule);
				}
			}
		}
		finally {
			// Also after an error in a later write: an admin must find each written schedule in the log.
			if (!written.isEmpty()) {
				logWrite(username, done, written);
			}
		}
		return written.isEmpty() ? new ListWriteResult.NotFound(fields.keys()) : new ListWriteResult.Written();
	}

	@Override
	public void switchOff(Collection<String> workflowKeys) {
		Map<String, String> switchedOff = new LinkedHashMap<>();
		try {
			schedules.findSwitchedOn(workflowKeys).forEach((key, workflowKey) -> {
				if (schedules.switchOff(key)) {
					switchedOff.put(key, workflowKey);
				}
			});
		}
		finally {
			// Also after an error in a later write: the next try does not find the written schedules any more.
			if (!switchedOff.isEmpty()) {
				logWrite("The move to a new owner switched off", switchedOff.keySet().stream(),
						switchedOff.values().stream());
			}
		}
	}

	@Override
	public void deleteOf(String workflowKey) {
		schedules.deleteByWorkflowKey(workflowKey);
	}

	private Examined examine(UserPrincipal sender, List<String> keys) {
		Map<String, ScheduleDocument> stored = schedules.findByKeys(keys)
			.stream()
			.collect(Collectors.toMap(ScheduleDocument::id, Function.identity(), (_, later) -> later));
		Set<String> workflowKeys = stored.values()
			.stream()
			.map(ScheduleDocument::workflowKey)
			.collect(Collectors.toSet());
		// With an unknown key, no write follows, so `VIEW` is sufficient: it does not examine the sender again.
		AccessLevel needed = stored.size() == keys.size() ? AccessLevel.EDIT : AccessLevel.VIEW;
		return switch (workflows.findByKeys(sender, workflowKeys, needed)) {
			case WorkflowsByKey.Permitted permitted -> new Examined(notFound(keys, stored, Set.of()),
					keys.stream()
						.filter(stored::containsKey)
						.map(stored::get)
						.map(schedule -> ScheduleView.of(schedule, permitted.workflows().get(schedule.workflowKey())))
						.toList());
			case WorkflowsByKey.Refused refused -> {
				List<String> notFound = notFound(keys, stored, refused.notFound());
				if (notFound.isEmpty()) {
					throw new ResourceAccessDeniedException(keys.stream()
						.filter(key -> refused.tooLow().contains(stored.get(key).workflowKey()))
						.toList());
				}
				yield new Examined(notFound, List.of());
			}
		};
	}

	private static List<String> notFound(List<String> keys, Map<String, ScheduleDocument> stored,
			Set<String> workflowsWithoutAccess) {
		return keys.stream()
			.filter(key -> !stored.containsKey(key)
					|| workflowsWithoutAccess.contains(stored.get(key).workflowKey()))
			.toList();
	}

	/// Empty when the schedule or the access to its workflow is gone. Each try examines the sender again: the other
	/// write can be the switch-off of a move to a new owner, and the old owner must not undo it.
	private Optional<ScheduleView> write(Supplier<Optional<ScheduleView>> examination, String key,
			ChangeFields change) {
		for (int tries = 1; tries <= MAX_WRITE_TRIES; tries++) {
			Optional<ScheduleView> stored = examination.get();
			if (stored.isEmpty()) {
				return Optional.empty();
			}
			ScheduleView changed = changed(stored.get(), change);
			if (update(examination, stored.get(), changed)) {
				return Optional.of(changed);
			}
		}
		throw new IllegalStateException(
				"The schedule " + key + " changed in each of " + MAX_WRITE_TRIES + " tries.");
	}

	/// With a next time, a write in the system database comes between the first examination and the update. During it, an
	/// admin can lock the sender or move the workflow, so only a second examination permits the update.
	private boolean update(Supplier<Optional<ScheduleView>> examination, ScheduleView stored, ScheduleView changed) {
		boolean examineAgain = changed.nextRunAt() != null;
		return keepAround(changed.nextRunAt(),
				() -> (!examineAgain || examination.get().isPresent()) && schedules.update(stored, changed));
	}

	private <T> T keepAround(@Nullable Instant nextRunAt, Supplier<T> write) {
		return nextRunAt == null ? write.get() : earliestNextTimes.keepAround(nextRunAt, write);
	}

	private ScheduleView changed(ScheduleView stored, ChangeFields change) {
		String name = change.name() == null ? stored.name() : change.name();
		String cron = change.cron() == null ? stored.cron() : change.cron();
		boolean enabled = change.enabled() == null ? stored.enabled() : change.enabled();
		if (stored.hasRuleAndSwitch(cron, enabled)) {
			return new ScheduleView(stored.key(), stored.workflow(), name, cron, enabled, stored.nextRunAt(),
					stored.skipped());
		}
		return new ScheduleView(stored.key(), stored.workflow(), name, cron, enabled,
				nextRunAt(cron, enabled, stored.workflow()), SkippedStarts.NONE);
	}

	/// Null also for a stored rule without a time in the next 10 years any more. Such a rule was correct before, for
	/// example the one for each February 29 that is a Sunday.
	private @Nullable Instant nextRunAt(String cron, boolean enabled, WorkflowForTrigger workflow) {
		if (!enabled) {
			return null;
		}
		Instant now = clock.instant();
		return CronRule.parse(cron, ZoneId.of(workflow.timeZone()), now)
			.map(rule -> rule.nextTimes(now, 1).getFirst())
			.orElse(null);
	}

	private static void logWrite(String username, String done, List<ScheduleView> written) {
		logWrite("The OpenCelium user " + username + " " + done, written.stream().map(ScheduleView::key),
				written.stream().map(schedule -> schedule.workflow().key()));
	}

	private static void logWrite(String done, Stream<String> keys, Stream<String> workflowKeys) {
		log.info(done + " " + named("schedule", keys) + " of " + named("workflow", workflowKeys) + ".");
	}

	private static String named(String noun, Stream<String> keys) {
		List<String> distinct = keys.distinct().toList();
		return "the " + noun + (distinct.size() == 1 ? " " : "s ") + String.join(", ", distinct);
	}

	List<ScheduleWithRuns> list(UserPrincipal reader) {
		return schedulesOf(workflows.findListed(reader));
	}

	List<ScheduleWithRuns> listAll(UserPrincipal reader) {
		return schedulesOf(workflows.findAll(reader));
	}

	/// Empty for an unknown workflow key and for no access: the 2 cases must give the same response.
	Optional<List<ScheduleWithRuns>> listOfWorkflow(UserPrincipal reader, String workflowKey) {
		return workflows.find(reader, workflowKey, AccessLevel.VIEW).map(workflow -> schedulesOf(List.of(workflow)));
	}

	private List<ScheduleWithRuns> schedulesOf(List<WorkflowForTrigger> readable) {
		// The database can give a workflow 2 times when its name changes during the read.
		Map<String, WorkflowForTrigger> byKey = readable.stream()
			.collect(Collectors.toMap(WorkflowForTrigger::key, Function.identity(), (_, later) -> later));
		return withRuns(schedules.findByWorkflowKeys(byKey.keySet())
			.stream()
			.map(stored -> ScheduleView.of(stored, byKey.get(stored.workflowKey())))
			.sorted(BY_NAMES)
			.toList());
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

	/// Ask before the write: after it, a failed lookup would give an error for a write that core did. A username can
	/// come from an IdP or a directory, so a control character in it must not forge another log line.
	private String printableUsernameOf(UserPrincipal user) {
		String userId = user.userId();
		return TerminalText.printable(users.usernamesOf(Set.of(userId)).getOrDefault(userId, userId));
	}

	private static String newKey() {
		byte[] bytes = new byte[KEY_BYTES];
		RANDOM.nextBytes(bytes);
		return KEY_FORM.encodeToString(bytes);
	}

	/// `notFound` also has the schedules without access to their workflow. `schedules` is for a write only when it is
	/// empty.
	private record Examined(List<String> notFound, List<ScheduleView> schedules) {

	}

}
