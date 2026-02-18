package com.projector;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks an interface for REST controller generation at compile time.
 *
 * <p>The annotation processor will generate a Spring {@code @RestController}
 * class that implements every method annotated with {@link Expose}.</p>
 *
 * <h3>Usage</h3>
 * <pre>{@code
 * @Projector("/api/users")
 * public interface UserApi {
 *
 *     @Expose(method = HttpMethod.GET, endpoint = "/all")
 *     List<User> getAllUsers();
 * }
 * }</pre>
 *
 * <p>The generated controller class will be named
 * {@code <InterfaceName>Controller} (e.g. {@code UserApiController}) and
 * will be placed in the same package as the annotated interface.</p>
 *
 * @see Expose
 * @see HttpMethod
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.SOURCE)
public @interface Projector {

    /**
     * The root request-mapping path for the generated controller.
     *
     * <p>Defaults to {@code ""} which signals the processor to derive the
     * path from the interface name (e.g. {@code UserApi} &rarr;
     * {@code /userapi}).</p>
     *
     * @return the root path
     */
    String value() default "";
}
