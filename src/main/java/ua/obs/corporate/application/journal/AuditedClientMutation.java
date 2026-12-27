package ua.obs.corporate.application.journal;

import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import static java.lang.annotation.ElementType.METHOD;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

/** Declares the attempted change independently of the service or method name. */
@Documented
@Target(METHOD)
@Retention(RUNTIME)
public @interface AuditedClientMutation {
    ClientChange value();
}
