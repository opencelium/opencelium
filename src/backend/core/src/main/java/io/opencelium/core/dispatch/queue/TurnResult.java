package io.opencelium.core.dispatch.queue;

/** What the turn of a run left behind, for the {@link RunQueue}: it decides about the place of the run and the next look. */
enum TurnResult {

	/** The transport took the job message. The engine reports the end of the run, possibly before the end of the turn. */
	GIVEN_TO_THE_ENGINE,

	/**
	 * No engine has the run after this turn: the run failed at its turn, or it waited for no turn any more. So the next
	 * waiting run can use the place at once.
	 */
	WITHOUT_AN_ENGINE,

	/**
	 * Another run has the reservation of the workflow, so the run got no turn and waits as before. The queue looks again at
	 * the end of the open run, and after its usual interval when another core instance has this run.
	 */
	WORKFLOW_RESERVED,

	/**
	 * The tenant of the run has as many open runs as it can have, because another turn was faster. The run got no turn and
	 * waits as before. The run of another tenant can use the place at once.
	 */
	TENANT_AT_ITS_LIMIT,

	/**
	 * The database did not take the turn, so the run probably still waits. Each other run of its tenant would have the same
	 * result now, so the queue asks for the runs of this tenant only later. The run of another tenant can use the place at
	 * once.
	 */
	NOT_WRITTEN

}
