package ua.obs.corporate.web.security;

import org.springframework.security.core.annotation.AuthenticationPrincipal;

import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import static java.lang.annotation.ElementType.PARAMETER;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

/** Resolves the authenticated principal; authorization remains in the application layer. */
@Documented
@Target(PARAMETER)
@Retention(RUNTIME)
@AuthenticationPrincipal
public @interface CurrentUser {
}
