package io.opencelium.core.monitoring.record;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.data.mongodb.core.schema.JsonSchemaObject;
import org.springframework.stereotype.Repository;

import io.opencelium.core.config.ProcessId;
import io.opencelium.core.monitoring.RunError;
import io.opencelium.core.monitoring.RunNode;
import io.opencelium.core.monitoring.RunState;
import io.opencelium.core.monitoring.RunView;
import io.opencelium.core.monitoring.StartedBy;
import io.opencelium.core.monitoring.StopRequest;
import io.opencelium.core.monitoring.WaitingRun;
import io.opencelium.core.monitoring.record.RunDocument.StoredError;
import io.opencelium.core.monitoring.record.RunDocument.StoredNode;
import io.opencelium.core.monitoring.record.RunDocument.StoredStop;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.workflow.WorkflowRevision;

import static org.springframework.data.mongodb.core.query.Criteria.where;

@Repository
class RunRepository {

	private final TenantDocuments documents;

	private final Clock clock;

	private final ProcessId processId;

	private final OpenRuns openRuns;

	RunRepository(TenantDocuments documents, Clock clock, ProcessId processId, OpenRuns openRuns) {
		this.documents = documents;
		this.clock = clock;
		this.processId = processId;
		this.openRuns = openRuns;
	}

	/** {@code false} when the reservation of the workflow or the run of the schedule for the same time refuses the run. */
	boolean insert(RunDocument run) {
		try {
			documents.insert(run);
			return true;
		}
		catch (DuplicateKeyException refused) {
			// Only the run ID, the reservation and the time of a schedule are unique here, and 2 equal random run IDs are
			// no practical case.
			if (run.reservedWorkflow() == null && run.startedBySchedule() == null) {
				throw refused;
			}
			return false;
		}
	}

	/** Without a condition of the access control: the caller must examine the access level on the workflow. */
	Optional<RunDocument> findById(String id) {
		return documents.findOne(RunDocument.class, where(RunDocument.ID).is(id));
	}

	/**
	 * A waiting run with the reservation of the same workflow comes first, because the database refuses each other
	 * reservation of the workflow until its end. Else the oldest run could stay the first one without a turn and hold
	 * each run after it.
	 */
	Optional<WaitingRun> findOldestWaiting(Instant at, Set<String> without, Set<String> withoutWorkflows) {
		return findOldestWaiting(at, without, where(RunDocument.WORKFLOW_KEY).nin(withoutWorkflows))
			.map(oldest -> findOldestWaiting(at, without,
					where(RunDocument.RESERVED_WORKFLOW).is(oldest.workflowKey())).orElse(oldest));
	}

	private Optional<WaitingRun> findOldestWaiting(Instant at, Set<String> without, Criteria ofTheWorkflows) {
		return documents
			.findFirstFields(RunDocument.class,
					canGetItsTurn(at).and(RunDocument.ID).nin(without).andOperator(ofTheWorkflows),
					Sort.by(RunDocument.REQUESTED_AT, RunDocument.ID), RunDocument.WORKFLOW_KEY)
			.map(found -> new WaitingRun(found.getString(RunDocument.ID), found.getString(RunDocument.WORKFLOW_KEY)));
	}

	/**
	 * Each reserved workflow counts, whatever the rest of the run record shows, because the database refuses each other
	 * reservation of it. The exception is a run that can still get its turn: it must not hold itself.
	 */
	Set<String> findWorkflowsWithAnOpenRun(Instant at) {
		Criteria open = isText(RunDocument.WORKFLOW_KEY).orOperator(afterTheTurn(RunState.WAITING),
				afterTheTurn(RunState.RUNNING));
		return Stream
			.concat(valuesOf(RunDocument.WORKFLOW_KEY, open),
					valuesOf(RunDocument.RESERVED_WORKFLOW,
							isText(RunDocument.RESERVED_WORKFLOW).norOperator(canGetItsTurn(at))))
			.collect(Collectors.toUnmodifiableSet());
	}

	boolean hasRunWithoutAnEnd(String workflowKey) {
		// 2 searches: in 1 search with both conditions, the database uses no index for the reservations.
		return exists(where(RunDocument.WORKFLOW_KEY).is(workflowKey)
			.and(RunDocument.STATE)
			.in(RunState.WAITING.text(), RunState.RUNNING.text()))
				|| exists(where(RunDocument.RESERVED_WORKFLOW).is(workflowKey));
	}

	boolean hasRunOf(String schedule, Instant dueAt) {
		return exists(where(RunDocument.SCHEDULE).is(schedule).and(RunDocument.DUE_AT).is(dueAt));
	}

	/** Each next time of a schedule is later than the last one, so the newest run has the last time. */
	void forEachNewestOfSchedules(Set<String> schedules, int most, BiConsumer<String, List<RunDocument>> action,
			Consumer<String> damaged) {
		forEachNewestOf(RunDocument.SCHEDULE, schedules, RunDocument.DUE_AT, most, action, damaged);
	}

	void forEachNewestOfWebhooks(Set<String> webhooks, int most, BiConsumer<String, List<RunDocument>> action,
			Consumer<String> damaged) {
		forEachNewestOf(RunDocument.WEBHOOK, webhooks, RunDocument.REQUESTED_AT, most, action, damaged);
	}

	/**
	 * The run records have only the fields that give the state, because the nodes of 1 run can have some megabytes. The 2
	 * fields must be in an index together, else the database reads each run of a trigger.
	 */
	private void forEachNewestOf(String triggerField, Set<String> triggers, String timeField, int most,
			BiConsumer<String, List<RunDocument>> action, Consumer<String> damaged) {
		documents.forEachValue(RunDocument.class, triggerField, triggers, Sort.by(Sort.Direction.DESC, timeField), most,
				action, damaged, RunDocument.STATE, RunDocument.REQUESTED_AT, RunDocument.START_BEFORE,
				RunDocument.TURN_AT, RunDocument.STARTED_AT, RunDocument.SIGN_OF_LIFE, RunDocument.LONGEST_DOWNTIME_END,
				RunDocument.STOP);
	}

	boolean isReservedByAnotherRun(WaitingRun run) {
		return exists(where(RunDocument.RESERVED_WORKFLOW).is(run.workflowKey()).and(RunDocument.ID).ne(run.run()));
	}

	Set<Integer> findReservedPlaces() {
		return documents
			.findFields(RunDocument.class, reservesAPlace(), Sort.unsorted(), RunDocument.RESERVED_PLACE)
			.stream()
			.map(found -> found.get(RunDocument.RESERVED_PLACE, Number.class).intValue())
			.collect(Collectors.toUnmodifiableSet());
	}

	long countReservedPlaces(Set<String> without, int most) {
		return documents.countUpTo(RunDocument.class, reservesAPlace().and(RunDocument.ID).nin(without), most);
	}

	private boolean exists(Criteria run) {
		return documents.countUpTo(RunDocument.class, run, 1) > 0;
	}

	long countWaiting(Instant at, int most) {
		return documents.countUpTo(RunDocument.class, canGetItsTurn(at), most);
	}

	long countWaitingOf(String workflowKey, Instant at, int most) {
		return documents.countUpTo(RunDocument.class,
				canGetItsTurn(at).andOperator(where(RunDocument.WORKFLOW_KEY).is(workflowKey)), most);
	}

	Optional<RunDocument> giveTurn(String id, Instant at, Duration longestDowntime) {
		return giveTurn(id, at, longestDowntime, new Update());
	}

	Optional<RunDocument> giveTurnWithReservations(WaitingRun run, boolean ofTheWorkflow, OptionalInt place, Instant at,
			Duration longestDowntime) {
		Update reservations = new Update();
		if (ofTheWorkflow) {
			reservations.set(RunDocument.RESERVED_WORKFLOW, run.workflowKey());
		}
		place.ifPresent(number -> reservations.set(RunDocument.RESERVED_PLACE, number));
		return giveTurn(run.run(), at, longestDowntime, reservations);
	}

	/**
	 * 1 operation of the database, so a run gets 1 turn, also when 2 core instances try it at the same time. Without
	 * the first sign of life, the run record is damaged after the turn: each read fails, and the run never gets its
	 * end. The user ID of the sender goes, because no later step needs it.
	 */
	private Optional<RunDocument> giveTurn(String id, Instant at, Duration longestDowntime, Update change) {
		return documents.findAndModify(RunDocument.class, canGetItsTurn(at).and(RunDocument.ID).is(id),
				withASignOfLife(change, at, Optional.of(longestDowntime)).set(RunDocument.TURN_AT, at)
					.set(RunDocument.PROCESS_ID, processId.value())
					.unset(RunDocument.SENDER_ID));
	}

	boolean keepWorkflow(String id, WorkflowRevision workflow) {
		return documents.update(RunDocument.class,
				new Criteria().andOperator(where(RunDocument.ID).is(id), openWith(RunState.WAITING)),
				new Update().set(RunDocument.WORKFLOW_NAME, workflow.name())
					.set(RunDocument.WORKFLOW_REVISION, workflow.revision())) > 0;
	}

	void keepSignsOfWaitingRuns(Set<String> ids) {
		Instant now = now();
		// 1 write for each longest downtime. It is almost always 1 write, because an admin changes the setting rarely.
		ids.stream()
			.collect(Collectors.groupingBy(openRuns::longestDowntimeOf, Collectors.toSet()))
			.forEach((downtime, ofIt) -> documents.update(RunDocument.class,
					new Criteria().andOperator(where(RunDocument.ID).in(ofIt), openWith(RunState.WAITING)),
					withASignOfLife(new Update(), now, downtime)));
	}

	boolean failWaiting(String id, Instant endedAt, List<RunError> errors) {
		return endWaiting(id, RunState.FAILED, endedAt, errors, new Update());
	}

	void endWaiting(String id, RunState state, Instant endedAt, List<RunError> errors, List<String> nodes) {
		endWaiting(id, state, endedAt, errors, new Update().set(RunDocument.NODES, notStarted(nodes)));
	}

	private boolean endWaiting(String id, RunState state, Instant endedAt, List<RunError> errors, Update change) {
		return change(id,
				where(RunDocument.ID).is(id).andOperator(where(RunDocument.STATE).is(RunState.WAITING.text())), state,
				ended(change, endedAt, errors));
	}

	/**
	 * The turn has the same condition on the state, and both are 1 operation of the database: of a stop and a turn at
	 * the same time, only 1 changes the run. No engine has the run, so this write is its end.
	 */
	boolean stopBeforeTheTurn(String id, StopRequest stop) {
		return documents.update(RunDocument.class,
				waitsForItsTurn(stop.requestedAt()).and(RunDocument.ID).is(id).and(RunDocument.STOP).is(null),
				ended(new Update(), stop.requestedAt(), List.of()).set(RunDocument.STOP, StoredStop.of(stop))
					.set(RunDocument.STATE, RunState.STOPPED.text())
					.unset(RunDocument.SENDER_ID)) > 0;
	}

	private static Criteria waitsForItsTurn(Instant at) {
		return withoutATurn().and(RunDocument.START_BEFORE).gt(at);
	}

	private static Criteria withoutATurn() {
		return where(RunDocument.STATE).is(RunState.WAITING.text()).and(RunDocument.TURN_AT).is(null);
	}

	/**
	 * The search for the next run, the counts and the turn must use the same condition: with a wider search, a run that
	 * never gets a turn could stay the first one and hold each run after it. The turn needs the workflow key, and also
	 * the user ID of the sender: only a run of a schedule or of a webhook has none.
	 */
	private static Criteria canGetItsTurn(Instant at) {
		return waitsForItsTurn(at).and(RunDocument.WORKFLOW_KEY)
			.type(JsonSchemaObject.Type.stringType())
			.orOperator(where(RunDocument.SENDER_ID).ne(null),
					where(RunDocument.STARTED_BY_KIND).in(StartedBy.Schedule.KIND, StartedBy.Webhook.KIND));
	}

	/** The state does not change: the engine decides what the stop prevents. */
	boolean keepStop(String id, StopRequest stop) {
		return documents.update(RunDocument.class,
				where(RunDocument.ID).is(id)
					.and(RunDocument.STOP).is(null)
					.orOperator(openWith(RunState.RUNNING), openWith(RunState.WAITING)),
				new Update().set(RunDocument.STOP, StoredStop.of(stop))) > 0;
	}

	/** 1 operation of the database, so a stop or an end at the same time wins. It is also a sign of life. */
	boolean keepContinued(String id, int restarts, Duration longestDowntime) {
		return documents.update(RunDocument.class,
				where(RunDocument.ID).is(id)
					.and(RunDocument.STOP).is(null)
					.orOperator(openWith(RunState.RUNNING), openWith(RunState.WAITING)),
				withASignOfLife(new Update().set(RunDocument.RESTARTS, restarts), now(),
						Optional.of(longestDowntime))) > 0;
	}

	/**
	 * The latest start time is no condition: the engine compares it directly before the start of the flow, and this
	 * write can come later, for example when the database answers slowly.
	 */
	boolean keepRunning(String id, Instant startedAt, ChangedNodes nodes) {
		Update change = new Update().set(RunDocument.STARTED_AT, startedAt);
		// A saved run that only gets its end: after a crash before this end, the next start must find the same downtime.
		if (!openRuns.isASavedRun(id)) {
			withASignOfLife(change, now(), openRuns.longestDowntimeOf(id));
		}
		return change(id, where(RunDocument.ID).is(id), RunState.RUNNING, with(nodes, change));
	}

	/** The change has the start too, because the write of the start possibly failed. */
	boolean end(String id, RunState state, Instant startedAt, Instant endedAt, ChangedNodes nodes,
			List<RunError> errors) {
		return change(id, where(RunDocument.ID).is(id), state,
				with(nodes, ended(new Update(), endedAt, errors).set(RunDocument.STARTED_AT, startedAt)));
	}

	/**
	 * Also gives each damaged run that can hold its workflow or a place of its tenant and that would never come to such
	 * an end. Only the run IDs, because a run record can have some megabytes.
	 */
	List<String> findWithACalculatedEnd(Instant at) {
		return idsOf(endedAt(at), withoutAnOpenState(isText(RunDocument.RESERVED_WORKFLOW)),
				withoutAnOpenState(reservesAPlace()));
	}

	List<String> findWithACalculatedEndOf(String workflowKey, Instant at) {
		return idsOf(endedAt(at).and(RunDocument.WORKFLOW_KEY).is(workflowKey),
				withoutAnOpenState(where(RunDocument.RESERVED_WORKFLOW).is(workflowKey)));
	}

	/** 1 search for each condition: in 1 search with all of them, the database uses no index for the reservations. */
	private List<String> idsOf(Criteria... conditions) {
		return Stream.of(conditions).flatMap(condition -> valuesOf(RunDocument.ID, condition)).distinct().toList();
	}

	/**
	 * {@code not().gt} and not {@code lte}: a latest start time that is no time is never later than another time, so
	 * its run must count as ended too.
	 */
	private static Criteria endedAt(Instant at) {
		return new Criteria().orOperator(withoutATurn().and(RunDocument.START_BEFORE).not().gt(at),
				afterTheTurn(RunState.WAITING).andOperator(SignOfLife.isLost(at)),
				afterTheTurn(RunState.RUNNING).andOperator(SignOfLife.isLost(at)));
	}

	private static Criteria withoutAnOpenState(Criteria reserved) {
		return reserved.and(RunDocument.STATE).nin(RunState.WAITING.text(), RunState.RUNNING.text());
	}

	private static Criteria isText(String field) {
		return where(field).type(JsonSchemaObject.Type.stringType());
	}

	/** No value of another type matches, so a damaged run record does not stop the read of the numbers. */
	private static Criteria reservesAPlace() {
		return where(RunDocument.RESERVED_PLACE).gte(1);
	}

	/** The condition must exclude a value of another type: 1 damaged run record would stop the whole search. */
	private Stream<String> valuesOf(String field, Criteria condition) {
		return documents.findFields(RunDocument.class, condition, Sort.unsorted(), field)
			.stream()
			.map(found -> found.getString(field));
	}

	/**
	 * The condition is the one of the search: nothing changes when the run got a turn, a sign of life or an end after
	 * the read of its run record. A stop in the meantime stays.
	 */
	void keepCalculatedEnd(RunDocument stored, RunView calculated) {
		documents.update(RunDocument.class,
				where(RunDocument.ID).is(stored.id())
					.and(RunDocument.STATE).is(stored.state())
					.orOperator(endedAt(clock.instant()), withoutAnOpenState(isText(RunDocument.RESERVED_WORKFLOW)),
							withoutAnOpenState(reservesAPlace())),
				endOf(calculated));
	}

	/** Refused when a stop or an end came after the read of the run record, because each of them changes the end. */
	boolean keepEndWithoutSavedData(RunDocument stored, RunView end) {
		Criteria unchanged = where(RunDocument.ID).is(stored.id()).and(RunDocument.STATE).is(stored.state());
		if (stored.stop() == null) {
			unchanged = unchanged.and(RunDocument.STOP).is(null);
		}
		return documents.update(RunDocument.class, unchanged, endOf(end)) > 0;
	}

	/** A run with a later turn belongs to the running core, not to an earlier start of it. */
	List<String> findOpenRunsOfThisProcess(Instant turnedUntil) {
		return valuesOf(RunDocument.ID,
				where(RunDocument.PROCESS_ID).is(processId.value())
					.and(RunDocument.TURN_AT).lte(turnedUntil)
					.and(RunDocument.STATE).in(RunState.WAITING.text(), RunState.RUNNING.text()))
			.toList();
	}

	/** Also a run whose end only the time gives so far. */
	boolean hasAnOpenRun() {
		return exists(new Criteria().orOperator(afterTheTurn(RunState.WAITING), afterTheTurn(RunState.RUNNING)));
	}

	private static Update endOf(RunView view) {
		Update change = ended(new Update(), view.endedAt(), view.errors())
			.set(RunDocument.STATE, view.state().text())
			.unset(RunDocument.SENDER_ID);
		return view.nodes() == null ? change : with(new ChangedNodes(view.nodes(), true), change);
	}

	Set<String> findStopped(Set<String> ids) {
		return valuesOf(RunDocument.ID, where(RunDocument.ID).in(ids).and(RunDocument.STOP).ne(null))
			.collect(Collectors.toUnmodifiableSet());
	}

	/** The engine gives a saved run of this process its end also after the longest downtime. */
	private boolean change(String id, Criteria run, RunState to, Update change) {
		Function<RunState, Criteria> open = openRuns.isASavedRun(id) ? RunRepository::afterTheTurn : this::openWith;
		return documents.update(RunDocument.class, run.orOperator(to.before().stream().map(open).toList()),
				change.set(RunDocument.STATE, to.text())) > 0;
	}

	/**
	 * Each write after the turn needs this condition, also one without a state, except a write that gives the end of a
	 * lost run. Else it changes an end, or a run that a read already shows as ended because its process is lost, and the
	 * next run of the same workflow is possibly open then.
	 */
	private Criteria openWith(RunState state) {
		return afterTheTurn(state).andOperator(SignOfLife.isNotLost(clock.instant()));
	}

	private static Criteria afterTheTurn(RunState state) {
		Criteria stored = where(RunDocument.STATE).is(state.text());
		return state == RunState.WAITING ? stored.and(RunDocument.TURN_AT).ne(null) : stored;
	}

	/** Each sign of life moves the end of the longest downtime, whose length stays the one of the turn. */
	private static Update withASignOfLife(Update change, Instant at, Optional<Duration> longestDowntime) {
		longestDowntime.ifPresent(downtime -> change.set(RunDocument.LONGEST_DOWNTIME_END, at.plus(downtime)));
		return change.set(RunDocument.SIGN_OF_LIFE, at);
	}

	/** In the precision of the database, so that a later read gives the same time. */
	private Instant now() {
		return clock.instant().truncatedTo(ChronoUnit.MILLIS);
	}

	/** The end and the reservations change in 1 write, so that no reservation stays without its run after a crash. */
	private static Update ended(Update change, Instant endedAt, List<RunError> errors) {
		return change.set(RunDocument.ENDED_AT, endedAt)
			.set(RunDocument.ERRORS, errors.stream().map(StoredError::of).toList())
			.unset(RunDocument.RESERVED_WORKFLOW)
			.unset(RunDocument.RESERVED_PLACE);
	}

	private static Map<String, StoredNode> notStarted(List<String> aliases) {
		Map<String, StoredNode> stored = new LinkedHashMap<>();
		aliases.forEach(alias -> stored.put(alias, StoredNode.of(RunNode.NOT_STARTED)));
		return stored;
	}

	private static Update with(ChangedNodes nodes, Update change) {
		if (!nodes.complete()) {
			nodes.byAlias().forEach((alias, node) -> change(StoredNode.of(node), alias, change));
			return change;
		}
		Map<String, StoredNode> stored = new LinkedHashMap<>();
		nodes.byAlias().forEach((alias, node) -> stored.put(alias, StoredNode.of(node)));
		return change.set(RunDocument.NODES, stored);
	}

	/**
	 * Names the fields and not the node: an alias can be {@code state}, for example, and Spring Data then takes
	 * {@code nodes.state} for a field of a node and writes to a wrong place. An alias has only letters, digits,
	 * {@code _} and {@code -}, so it is a safe field name.
	 */
	private static void change(StoredNode node, String alias, Update change) {
		node.forEachField((field, value) -> {
			String path = RunDocument.NODES + "." + alias + "." + field;
			if (value == null) {
				change.unset(path);
			}
			else {
				change.set(path, value);
			}
		});
	}

}
