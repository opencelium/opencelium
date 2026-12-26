/**
 * The bootstrap configuration: the properties of the yml file and of the env file, the data directory, the clock, the
 * MongoDB connection, the body formats and the body limits, the places that let core handle only 1 or a few requests of
 * a kind at the same time for each OpenCelium user, the header {@code If-Match} of a change, the script engine, and the API documentation.
 * <p>
 * <b>API for other features:</b> the types in this package, and the MongoDB connection in {@code mongo}. Each other
 * type is in a sub-package, which other features cannot use.
 * <p>
 * <b>Endpoints:</b> none.
 * <p>
 * <b>Parts:</b>
 * <ul>
 * <li>{@code bootstrap}: the beans of the properties, of the data directory and of the clock, and the failure reports
 * of a bad bootstrap property and of a bad env file.</li>
 * <li>{@code web}: the body formats and the body limits for each endpoint: the size limit of a request body, no YAML
 * body, the limit of a form body and the answer to refused request parameters.</li>
 * <li>{@code apidocs}: the bootstrap property and the fixed values of the API documentation, and the parts of the
 * OpenAPI document that no endpoint gives.</li>
 * <li>{@code script}: the script engine of the installation, which only the self-host mode has.</li>
 * <li>{@code mongo}: the MongoDB connection. It is open to other features as {@code config::mongo}.</li>
 * </ul>
 * No part uses another part, and this package uses no sub-package.
 * <p>
 * Each other feature builds on this one, so it can use no other feature: the list of the annotation is empty, and the
 * build fails on a use of any other feature.
 */
@ApplicationModule(allowedDependencies = {})
package io.opencelium.core.config;

import org.springframework.modulith.ApplicationModule;
