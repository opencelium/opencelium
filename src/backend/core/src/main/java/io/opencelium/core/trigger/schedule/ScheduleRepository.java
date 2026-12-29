package io.opencelium.core.trigger.schedule;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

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

	/// False when the schedule is gone, or when another write changed its rule or its switch after the read: the next
	/// time is for the read ones. Without a change of these 2, the stored next time stays, also a newer one.
	boolean update(ScheduleView read, ScheduleView changed) {
		Update change = new Update().set(ScheduleDocument.CRON, changed.cron())
			.set(ScheduleDocument.ENABLED, changed.enabled());
		if (!changed.name().equals(read.name())) {
			change.set(ScheduleDocument.NAME, changed.name());
		}
		if (!read.hasRuleAndSwitch(changed.cron(), changed.enabled())) {
			change.set(ScheduleDocument.NEXT_RUN_AT, changed.nextRunAt());
		}
		return documents.update(ScheduleDocument.class,
				where(ScheduleDocument.ID).is(read.key())
					.and(ScheduleDocument.CRON).is(read.cron())
					.and(ScheduleDocument.ENABLED).is(read.enabled()),
				change) > 0;
	}

	boolean delete(String key) {
		return documents.delete(ScheduleDocument.class, where(ScheduleDocument.ID).is(key)) > 0;
	}

}
