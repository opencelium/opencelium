package io.opencelium.core.auth;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * An endpoint whose requests wait in line: core handles only a few of them at the same time for each OpenCelium user, in
 * most lines 1, until it sent the full response. The feature of the endpoint registers the line for its paths, with the
 * limits of the line.
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface InUserLine {

}
