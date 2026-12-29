package io.opencelium.core.trigger.schedule;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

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
	List<ScheduleDocument> findByWorkflowKeys(Collection<String> workflowKeys) {
		return documents.find(ScheduleDocument.class, where(ScheduleDocument.WORKFLOW_KEY).in(workflowKeys));
	}

}
