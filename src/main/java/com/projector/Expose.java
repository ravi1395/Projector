package com.projector;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a method inside a {@link Projector}-annotated interface for
 * REST endpoint generation at compile time.
 *
 * <h3>Usage</h3>
 * <pre>{@code
 * @Expose(method = HttpMethod.POST, endpoint = "/create")
 * User createUser(User user);
 * }</pre>
 *
 * <p>If {@code method} is omitted it defaults to {@link HttpMethod#GET}.
 * If {@code endpoint} is omitted it defaults to the declared method name
 * (e.g. {@code createUser} &rarr; {@code /createUser}).</p>
 *
 * @see Projector
 * @see HttpMethod
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.SOURCE)
public @interface Expose {

    /**
     * The HTTP method for this endpoint.
     *
     * @return the HTTP method (default {@link HttpMethod#GET})
     */
    HttpMethod method() default HttpMethod.GET;

    /**
     * The endpoint path appended to the controller's root path.
     *
     * <p>Defaults to {@code ""} which signals the processor to use the
     * declared Java method name prefixed with {@code /}.</p>
     *
     * @return the endpoint path
     */
    String endpoint() default "";
}
