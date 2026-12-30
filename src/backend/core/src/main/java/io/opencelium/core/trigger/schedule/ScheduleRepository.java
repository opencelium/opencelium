package io.opencelium.core.trigger.schedule;

import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Repository;

import io.opencelium.core.tenant.TenantDocuments;

import static org.springframework.data.mongodb.core.query.Criteria.where;

@Repository
class ScheduleRepository {

	private final TenantDocuments documents;

	ScheduleRepository(TenantDocuments documents) {
		this.documents = documents;
	}

	void insert(ScheduleDocument schedule) {
		documents.insert(schedule);
	}

	/// Without an access condition: the caller must examine the access level on the workflow.
	Optional<ScheduleDocument> findByKey(String key) {
		return documents.findOne(ScheduleDocument.class, where(ScheduleDocument.ID).is(key));
	}

	/// Without an access condition, the same as [#findByKey].
	List<ScheduleDocument> findByKeys(Collection<String> keys) {
		return documents.find(ScheduleDocument.class, where(ScheduleDocument.ID).in(keys));
	}

	/// Without an access condition, the same as [#findByKey].
	List<ScheduleDocument> findByWorkflowKeys(Collection<String> workflowKeys) {
		return documents.find(ScheduleDocument.class, where(ScheduleDocument.WORKFLOW_KEY).in(workflowKeys));
	}

	/// The workflow key of each schedule that is on, by the schedule key. Without an access condition, the same as
	/// [#findByKey].
	Map<String, String> findSwitchedOn(Collection<String> workflowKeys) {
		Map<String, String> found = new LinkedHashMap<>();
		documents
			.findFields(ScheduleDocument.class,
					where(ScheduleDocument.WORKFLOW_KEY).in(workflowKeys).and(ScheduleDocument.ENABLED).is(true),
					Sort.unsorted(), ScheduleDocument.WORKFLOW_KEY)
			.forEach(fields -> found.put(fields.getString(ScheduleDocument.ID),
					fields.getString(ScheduleDocument.WORKFLOW_KEY)));
		return found;
	}

	/// False when the schedule is gone, or when another write changed its rule or its switch after the read: the next
	/// time is for the read ones. Without a change of these 2, the stored next time and the count of the skipped starts
	/// stay, also newer ones.
	boolean update(ScheduleView read, ScheduleView changed) {
		Update change = new Update().set(ScheduleDocument.CRON, changed.cron())
			.set(ScheduleDocument.ENABLED, changed.enabled());
		if (!changed.name().equals(read.name())) {
			change.set(ScheduleDocument.NAME, changed.name());
		}
		if (!read.hasRuleAndSwitch(changed.cron(), changed.enabled())) {
			change.set(ScheduleDocument.NEXT_RUN_AT, changed.nextRunAt()).unset(ScheduleDocument.SKIPPED);
		}
		return documents.update(ScheduleDocument.class,
				where(ScheduleDocument.ID).is(read.key())
					.and(ScheduleDocument.CRON).is(read.cron())
					.and(ScheduleDocument.ENABLED).is(read.enabled()),
				change) > 0;
	}

	/// Each schedule that is on, with a next time that is not after the moment. Without an access condition, the same as
	/// [#findByKey].
	List<ScheduleDocument> findDue(Instant at) {
		return documents.find(ScheduleDocument.class,
				where(ScheduleDocument.ENABLED).is(true).and(ScheduleDocument.NEXT_RUN_AT).lte(at));
	}

	/// Has the same conditions as [#findDue]. Else a time that no look finds would keep the tenant due for ever.
	Optional<Instant> findEarliestNextTime() {
		return documents
			.findFirstFields(ScheduleDocument.class,
					where(ScheduleDocument.ENABLED).is(true).and(ScheduleDocument.NEXT_RUN_AT).ne(null),
					Sort.by(ScheduleDocument.NEXT_RUN_AT), ScheduleDocument.NEXT_RUN_AT)
			.map(fields -> fields.getDate(ScheduleDocument.NEXT_RUN_AT).toInstant());
	}

	/// The condition has all that gave the new time: a change, a switch or another core instance can write in between, and
	/// this write must not undo it.
	void keepNextTime(DueSchedule read, @Nullable Instant nextRunAt) {
		keepNextTime(read, nextRunAt, new Update());
	}

	/// 1 write with the next time, so that its condition also refuses a second count of the same time.
	void countSkippedStart(DueSchedule read, @Nullable Instant nextRunAt, SkippedStart skipped) {
		keepNextTime(read, nextRunAt,
				new Update().inc(ScheduleDocument.SKIPPED_COUNT, 1L)
					.set(ScheduleDocument.LAST_SKIPPED_AT, skipped.at())
					.set(ScheduleDocument.LAST_SKIPPED_CODE, skipped.reason().code()));
	}

	private void keepNextTime(DueSchedule read, @Nullable Instant nextRunAt, Update change) {
		documents.update(ScheduleDocument.class,
				where(ScheduleDocument.ID).is(read.key())
					.and(ScheduleDocument.CRON).is(read.cron())
					.and(ScheduleDocument.ENABLED).is(true)
					.and(ScheduleDocument.NEXT_RUN_AT).is(read.nextRunAt()),
				change.set(ScheduleDocument.NEXT_RUN_AT, nextRunAt));
	}

	/// False when the schedule is gone or off already.
	boolean switchOff(String key) {
		return documents.update(ScheduleDocument.class,
				where(ScheduleDocument.ID).is(key).and(ScheduleDocument.ENABLED).is(true),
				new Update().set(ScheduleDocument.ENABLED, false)
					.set(ScheduleDocument.NEXT_RUN_AT, null)
					.unset(ScheduleDocument.SKIPPED)) > 0;
	}

	boolean delete(String key) {
		return documents.delete(ScheduleDocument.class, where(ScheduleDocument.ID).is(key)) > 0;
	}

	void deleteByWorkflowKey(String workflowKey) {
		documents.delete(ScheduleDocument.class, where(ScheduleDocument.WORKFLOW_KEY).is(workflowKey));
	}

}
