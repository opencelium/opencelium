/**
 * The triggers of the workflows: what starts a run. The feature has 1 trigger, the request of an OpenCelium user. A
 * trigger holds no rule of a start: the feature {@code dispatch} holds these rules, the same for each trigger.
 * <p>
 * <b>API for other features:</b> none.
 * <p>
 * <b>Endpoint:</b> {@code RunStartController}: the start of 1 workflow. It answers with the run record in the JSON form of
 * the feature {@code monitoring}, the same as the read of a run record.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other.
 */
@ApplicationModule(allowedDependencies = { "auth", "config", "dispatch", "monitoring" })
package io.opencelium.core.trigger;

import org.springframework.modulith.ApplicationModule;
