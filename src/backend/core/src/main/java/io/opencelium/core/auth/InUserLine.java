package io.opencelium.core.auth;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * An endpoint whose requests wait in line: core handles only 1 of them at a time for each OpenCelium user, until it sent
 * the full response. The feature of the endpoint registers the line for its paths.
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface InUserLine {

}
