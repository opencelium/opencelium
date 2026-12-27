package io.opencelium.core.dispatch.queue;

/** What the turn of a run left behind, for the {@link RunQueue}: it decides about the place of the run and the next look. */
enum TurnResult {

	/** The transport took the job message. The engine reports the end of the run, possibly before the end of the turn. */
	GIVEN_TO_THE_ENGINE,

	/** No engine has the run and none gets it: the run got no turn, or it failed at its turn. */
	WITHOUT_AN_ENGINE,

	/**
	 * The database did not take the turn, so the run probably still waits. Each other run would have the same result now, so
	 * the queue looks again only later.
	 */
	NOT_WRITTEN

}
