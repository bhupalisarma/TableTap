package com.tabletap.common.events;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares the wire name and schema version of a {@link DomainEvent}. Bump {@link #version()} on any
 * incompatible payload change.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface EventType {

    /** Wire name, e.g. {@code OrderPlaced}. */
    String name();

    int version() default 1;
}
