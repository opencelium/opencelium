package io.opencelium.core.dispatch.queue;

enum TurnResult {

	GIVEN_TO_THE_ENGINE,

	WITHOUT_AN_ENGINE,

	WORKFLOW_RESERVED,

	TENANT_AT_ITS_LIMIT,

	NOT_WRITTEN

}
