/**
 * The triggers of the workflows: what starts a run. The feature has 1 trigger, the request of an OpenCelium user. It also
 * has the stop of a run by an OpenCelium user. It holds no rule of a start or of a stop: the feature {@code dispatch} holds
 * these rules, the same for each trigger.
 * <p>
 * <b>API for other features:</b> none.
 * <p>
 * <b>Endpoints:</b> {@code request.RunStartController}: the start of 1 workflow. {@code request.RunStopController}: the
 * stop of 1 run. The 2 endpoints answer with the run record in the JSON form of the feature {@code monitoring}, the same as
 * the read of a run record.
 * <p>
 * <b>Parts:</b>
 * <ul>
 * <li>{@code request}: the start and the stop of a run by a request of an OpenCelium user.</li>
 * </ul>
 * This package uses no sub-package.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other.
 */
@ApplicationModule(allowedDependencies = { "auth", "config", "dispatch", "monitoring" })
package io.opencelium.core.trigger;

import org.springframework.modulith.ApplicationModule;
